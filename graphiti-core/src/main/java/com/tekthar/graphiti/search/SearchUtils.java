// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_utils.py and graphiti_core/helpers.py (normalize_l2) (Graphiti v0.31.2), by
// way of graphiti-net.

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.utils.Concurrency;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The driver-independent parts of upstream's {@code search_utils.py}: fusion, rerankers, embedding loading and the
 * guards upstream applies before handing a search to the database.
 *
 * <p>Upstream's query building (Cypher, Lucene) belongs to the drivers and is not here. The search wrappers below
 * ({@link #edgeFulltextSearch} and friends) add the checks upstream's generic path makes in core: full-text queries
 * that are too long return nothing, and breadth-first searches without origins return nothing.
 */
public final class SearchUtils {
    /**
     * Upstream {@code MAX_QUERY_LENGTH}: full-text queries with this many words (plus group ids) or more return
     * nothing.
     */
    public static final int MAX_QUERY_LENGTH = 128;

    private SearchUtils() {
    }

    /**
     * Cosine similarity of two vectors, or 0 when either has zero length (norm). Computed in double precision, as
     * NumPy does on Python floats.
     *
     * @throws IllegalArgumentException the vectors differ in length
     */
    public static double calculateCosineSimilarity(float[] vector1, float[] vector2) {
        Objects.requireNonNull(vector1, "vector1");
        Objects.requireNonNull(vector2, "vector2");
        if (vector1.length != vector2.length) {
            throw new IllegalArgumentException("Vectors must have the same length.");
        }
        double dot = 0;
        double norm1 = 0;
        double norm2 = 0;
        for (int i = 0; i < vector1.length; i++) {
            double a = vector1[i];
            double b = vector2[i];
            dot += a * b;
            norm1 += a * a;
            norm2 += b * b;
        }
        norm1 = Math.sqrt(norm1);
        norm2 = Math.sqrt(norm2);
        if (norm1 == 0 || norm2 == 0) {
            return 0;
        }
        return dot / (norm1 * norm2);
    }

    /**
     * Whether a full-text query is too long to run, by upstream's rule for its default (Lucene) backend: the number of
     * space-separated words plus the number of group ids reaches {@link #MAX_QUERY_LENGTH}.
     *
     * @param query the query text
     * @param groupIds the group ids the search is restricted to, or {@code null}
     */
    public static boolean isFulltextQueryTooLong(String query, List<String> groupIds) {
        Objects.requireNonNull(query, "query");
        // Python's len(query.split(' ')): the number of spaces plus one (String.split would drop trailing empties).
        // Lucene escaping adds backslashes but never spaces, so the escaped query upstream measures has the same count.
        int words = 1;
        for (int i = 0; i < query.length(); i++) {
            if (query.charAt(i) == ' ') {
                words++;
            }
        }
        return words + (groupIds == null ? 0 : groupIds.size()) >= MAX_QUERY_LENGTH;
    }

    /** {@link #rrf(List, int, double)} with upstream's rank constant 1 and minimum score 0. */
    public static ScoredUuids rrf(List<? extends List<String>> results) {
        return rrf(results, 1, 0);
    }

    /** {@link #rrf(List, int, double)} with upstream's rank constant 1. */
    public static ScoredUuids rrf(List<? extends List<String>> results, double minScore) {
        return rrf(results, 1, minScore);
    }

    /**
     * Reciprocal rank fusion: each list adds {@code 1 / (rank + rankConst)} (rank from 0) to each id's score. Ids are
     * returned best first; ties keep the order in which the ids were first seen.
     *
     * @param results rankings of ids, each best first
     * @param rankConst the rank constant; upstream uses 1
     * @param minScore ids scoring below this are dropped
     * @return the fused ids and their scores
     * @throws ArithmeticException a rank plus {@code rankConst} is 0, as upstream's {@code ZeroDivisionError}
     */
    public static ScoredUuids rrf(List<? extends List<String>> results, int rankConst, double minScore) {
        Objects.requireNonNull(results, "results");
        Map<String, Double> scores = new HashMap<>();
        List<String> order = new ArrayList<>();
        for (List<String> result : results) {
            for (int i = 0; i < result.size(); i++) {
                String uuid = result.get(i);
                Double score = scores.get(uuid);
                if (score == null) {
                    order.add(uuid);
                    score = 0.0;
                }
                // Python raises ZeroDivisionError where the rank plus the constant is 0; so does the port.
                int denominator = i + rankConst;
                if (denominator == 0) {
                    throw new ArithmeticException("division by zero");
                }
                scores.put(uuid, score + (1.0 / denominator));
            }
        }
        return keepSortedDescending(order, scores, minScore);
    }

    /** {@link #maximalMarginalRelevance(float[], Map, double, double)} with upstream's defaults. */
    public static ScoredUuids maximalMarginalRelevance(float[] queryVector, Map<String, float[]> candidates) {
        return maximalMarginalRelevance(queryVector, candidates, SearchDefaults.DEFAULT_MMR_LAMBDA, -2.0);
    }

    /** {@link #maximalMarginalRelevance(float[], Map, double, double)} with upstream's default minimum score -2. */
    public static ScoredUuids maximalMarginalRelevance(float[] queryVector, Map<String, float[]> candidates,
            double mmrLambda) {
        return maximalMarginalRelevance(queryVector, candidates, mmrLambda, -2.0);
    }

    /**
     * Maximal marginal relevance: {@code lambda * sim(query, c) + (lambda - 1) * max sim(c, other)}, where candidate
     * embeddings are L2-normalised and the query vector is used as given. Best first; ties keep the candidates' order.
     *
     * @param queryVector the query embedding
     * @param candidates candidate ids and embeddings, in iteration order
     * @param mmrLambda relevance-versus-diversity weight
     * @param minScore candidates scoring below this are dropped; upstream's default is -2
     * @return the ids and their scores
     */
    public static ScoredUuids maximalMarginalRelevance(float[] queryVector, Map<String, float[]> candidates,
            double mmrLambda, double minScore) {
        Objects.requireNonNull(queryVector, "queryVector");
        Objects.requireNonNull(candidates, "candidates");

        double[] query = new double[queryVector.length];
        for (int i = 0; i < queryVector.length; i++) {
            query[i] = queryVector[i];
        }
        List<String> uuids = new ArrayList<>();
        Map<String, double[]> candidateArrays = new HashMap<>();
        for (Map.Entry<String, float[]> entry : candidates.entrySet()) {
            if (!candidateArrays.containsKey(entry.getKey())) {
                uuids.add(entry.getKey());
            }
            candidateArrays.put(entry.getKey(), normalizeL2(entry.getValue()));
        }

        int n = uuids.size();
        double[][] similarity = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < i; j++) {
                double value = dot(candidateArrays.get(uuids.get(i)), candidateArrays.get(uuids.get(j)));
                similarity[i][j] = value;
                similarity[j][i] = value;
            }
        }

        Map<String, Double> mmrScores = new HashMap<>();
        for (int i = 0; i < n; i++) {
            // The row includes the zero diagonal, so max_sim is never below 0 (as upstream's np.max over the row).
            double maxSim = Double.NEGATIVE_INFINITY;
            for (int j = 0; j < n; j++) {
                maxSim = Math.max(maxSim, similarity[i][j]);
            }
            String uuid = uuids.get(i);
            mmrScores.put(uuid, (mmrLambda * dot(query, candidateArrays.get(uuid))) + ((mmrLambda - 1) * maxSim));
        }
        return keepSortedDescending(uuids, mmrScores, minScore);
    }

    /** {@link #nodeDistanceReranker(GraphDriver, List, String, double)} with minimum score 0. */
    public static ScoredUuids nodeDistanceReranker(GraphDriver driver, List<String> nodeUuids, String centerNodeUuid) {
        return nodeDistanceReranker(driver, nodeUuids, centerNodeUuid, 0);
    }

    /**
     * Reranks entities by graph distance to a centre node: neighbours of the centre (joined by a fact) first, scoring
     * 1; other nodes after them, scoring 0 (upstream's {@code 1 / inf}); the centre node itself, if among the
     * candidates, comes first with score 10 ({@code 1 / 0.1}). Order within each group is kept.
     *
     * @param driver the graph driver
     * @param nodeUuids the candidate entity ids, in their current order
     * @param centerNodeUuid the centre entity
     * @param minScore ids scoring below this are dropped. Non-neighbours (score 0) are kept at 0.
     * @return the ids and their scores
     */
    public static ScoredUuids nodeDistanceReranker(GraphDriver driver, List<String> nodeUuids, String centerNodeUuid,
            double minScore) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(nodeUuids, "nodeUuids");
        Objects.requireNonNull(centerNodeUuid, "centerNodeUuid");

        List<String> filteredUuids = new ArrayList<>();
        for (String uuid : nodeUuids) {
            if (!uuid.equals(centerNodeUuid)) {
                filteredUuids.add(uuid);
            }
        }

        Set<String> connected = filteredUuids.isEmpty()
                ? Collections.<String>emptySet()
                : driver.searchOps().getConnectedNodeUuids(centerNodeUuid, filteredUuids);

        // Upstream scores neighbours 1 and everything else infinity, sorts ascending (stable), then reports 1 / score.
        Map<String, Double> scores = new HashMap<>();
        for (String uuid : filteredUuids) {
            scores.put(uuid, connected.contains(uuid) ? 1.0 : Double.POSITIVE_INFINITY);
        }
        List<String> ordered = new ArrayList<>(filteredUuids);
        ordered.sort((a, b) -> compareScores(scores.get(a), scores.get(b)));

        if (nodeUuids.contains(centerNodeUuid)) {
            scores.put(centerNodeUuid, 0.1);
            ordered.add(0, centerNodeUuid);
        }

        List<String> kept = new ArrayList<>();
        List<Double> keptScores = new ArrayList<>();
        for (String uuid : ordered) {
            double score = 1 / scores.get(uuid);
            if (score >= minScore) {
                kept.add(uuid);
                keptScores.add(score);
            }
        }
        return new ScoredUuids(kept, keptScores);
    }

    /** {@link #episodeMentionsReranker(GraphDriver, List, double)} with minimum score 0. */
    public static ScoredUuids episodeMentionsReranker(GraphDriver driver, List<? extends List<String>> nodeUuids) {
        return episodeMentionsReranker(driver, nodeUuids, 0);
    }

    /**
     * Reranks entities by how many episodes mention them, most first. The rankings are first fused with
     * {@link #rrf(List)}, whose order breaks ties. Entities with no mentions score 0.
     *
     * @param driver the graph driver
     * @param nodeUuids rankings of entity ids from the search methods
     * @param minScore ids with fewer mentions than this are dropped
     * @return the ids and their mention counts
     */
    public static ScoredUuids episodeMentionsReranker(GraphDriver driver, List<? extends List<String>> nodeUuids,
            double minScore) {
        return episodeMentionsReranker(driver, nodeUuids, minScore, null);
    }

    /**
     * As the public overload; {@code mentionCounts}, when given, replaces the driver's counts (search passes
     * readable-mention counts when an access filter is set).
     */
    static ScoredUuids episodeMentionsReranker(GraphDriver driver, List<? extends List<String>> nodeUuids,
            double minScore, Map<String, Integer> mentionCounts) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(nodeUuids, "nodeUuids");

        List<String> sortedUuids = rrf(nodeUuids).getUuids();
        Map<String, Integer> counts = mentionCounts;
        if (counts == null) {
            counts = sortedUuids.isEmpty()
                    ? Collections.<String, Integer>emptyMap()
                    : driver.graphOps().countEpisodeMentions(sortedUuids);
        }
        Map<String, Double> scores = new HashMap<>();
        for (String uuid : sortedUuids) {
            Integer count = counts.get(uuid);
            scores.put(uuid, count == null ? 0.0 : (double) count);
        }
        return keepSortedDescending(sortedUuids, scores, minScore);
    }

    /**
     * The stored name embeddings of these entities, keyed by id, in the order given; entities without one are left
     * out. The nodes' {@code nameEmbedding} is left as it was.
     */
    public static Map<String, float[]> getEmbeddingsForNodes(GraphDriver driver, List<EntityNode> nodes) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(nodes, "nodes");
        List<float[]> originals = new ArrayList<>(nodes.size());
        for (EntityNode node : nodes) {
            originals.add(node.getNameEmbedding());
        }
        try {
            driver.entityNodeOps().loadEmbeddingsBulk(nodes);
            return collect(nodes, EntityNode::getUuid, EntityNode::getNameEmbedding);
        } finally {
            for (int i = 0; i < nodes.size(); i++) {
                nodes.get(i).setNameEmbedding(originals.get(i));
            }
        }
    }

    /**
     * The stored fact embeddings of these facts, keyed by id, in the order given; facts without one are left out. The
     * edges' {@code factEmbedding} is left as it was.
     */
    public static Map<String, float[]> getEmbeddingsForEdges(GraphDriver driver, List<EntityEdge> edges) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(edges, "edges");
        List<float[]> originals = new ArrayList<>(edges.size());
        for (EntityEdge edge : edges) {
            originals.add(edge.getFactEmbedding());
        }
        try {
            driver.entityEdgeOps().loadEmbeddingsBulk(edges);
            return collect(edges, EntityEdge::getUuid, EntityEdge::getFactEmbedding);
        } finally {
            for (int i = 0; i < edges.size(); i++) {
                edges.get(i).setFactEmbedding(originals.get(i));
            }
        }
    }

    /**
     * The stored name embeddings of these communities, keyed by id, in the order given; communities without one are
     * left out. The communities' {@code nameEmbedding} is left as it was.
     */
    public static Map<String, float[]> getEmbeddingsForCommunities(GraphDriver driver,
            List<CommunityNode> communities) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(communities, "communities");
        List<float[]> originals = new ArrayList<>(communities.size());
        for (CommunityNode community : communities) {
            originals.add(community.getNameEmbedding());
        }
        try {
            for (CommunityNode community : communities) {
                driver.communityNodeOps().loadNameEmbedding(community);
            }
            return collect(communities, CommunityNode::getUuid, CommunityNode::getNameEmbedding);
        } finally {
            for (int i = 0; i < communities.size(); i++) {
                communities.get(i).setNameEmbedding(originals.get(i));
            }
        }
    }

    /**
     * The episodes that state these facts: the facts' episode ids, in order, cut to {@code limit} ids before lookup
     * (as upstream). {@code nodes} is unused, as upstream.
     */
    public static List<EpisodicNode> getEpisodesByMentions(GraphDriver driver, List<EntityNode> nodes,
            List<EntityEdge> edges, int limit) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(edges, "edges");
        List<String> episodeUuids = new ArrayList<>();
        outer:
        for (EntityEdge edge : edges) {
            for (String uuid : edge.getEpisodes()) {
                if (episodeUuids.size() >= limit) {
                    break outer;
                }
                episodeUuids.add(uuid);
            }
        }
        return driver.episodeNodeOps().getByUuids(episodeUuids);
    }

    /** {@link #getEpisodesByMentions(GraphDriver, List, List, int)} with {@link SearchDefaults#RELEVANT_SCHEMA_LIMIT}. */
    public static List<EpisodicNode> getEpisodesByMentions(GraphDriver driver, List<EntityNode> nodes,
            List<EntityEdge> edges) {
        return getEpisodesByMentions(driver, nodes, edges, SearchDefaults.RELEVANT_SCHEMA_LIMIT);
    }

    /**
     * For each entity, the ids of the episodes in the entity's group that mention it (graphiti-net helper, used by
     * {@link EpisodeAccessFilter} and to report an entity's source episodes). One
     * {@code getEpisodeUuidsByEntityNodeUuids} call for every distinct entity.
     *
     * @param driver the graph driver
     * @param nodes the entities
     * @param maxCoroutines unused since the lookup became one batched call; kept for compatibility
     * @param cancellationToken unused; the driver call takes none
     * @return every distinct entity id as a key, each with its episode ids in the driver's order
     */
    public static Map<String, List<String>> getMentioningEpisodeUuids(GraphDriver driver, List<EntityNode> nodes,
            Integer maxCoroutines, CancellationToken cancellationToken) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(nodes, "nodes");
        Set<String> distinct = new LinkedHashSet<>();
        for (EntityNode node : nodes) {
            distinct.add(node.getUuid());
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (distinct.isEmpty()) {
            return result;
        }
        List<String> uuids = new ArrayList<>(distinct);
        Map<String, List<String>> found = driver.episodeNodeOps().getEpisodeUuidsByEntityNodeUuids(uuids);
        for (String uuid : uuids) {
            List<String> episodes = found.get(uuid);
            result.put(uuid, episodes == null ? Collections.<String>emptyList() : episodes);
        }
        return result;
    }

    /** {@link #getMentioningEpisodeUuids(GraphDriver, List, Integer, CancellationToken)} without options. */
    public static Map<String, List<String>> getMentioningEpisodeUuids(GraphDriver driver, List<EntityNode> nodes) {
        return getMentioningEpisodeUuids(driver, nodes, null, CancellationToken.NONE);
    }

    /** The entities mentioned by these episodes, without duplicates. */
    public static List<EntityNode> getMentionedNodes(GraphDriver driver, List<EpisodicNode> episodes) {
        Objects.requireNonNull(driver, "driver");
        return driver.graphOps().getMentionedNodes(episodes);
    }

    /** The communities with any of these entities as a member, without duplicates. */
    public static List<CommunityNode> getCommunitiesByNodes(GraphDriver driver, List<EntityNode> nodes) {
        Objects.requireNonNull(driver, "driver");
        return driver.graphOps().getCommunitiesByNodes(nodes);
    }

    /**
     * Hybrid entity search for several queries at once: one full-text search per query and one vector search per
     * embedding, each with limit {@code 2 * limit}, fused with {@link #rrf(List)} and deduplicated.
     *
     * @param queries text queries
     * @param embeddings query embeddings; empty for full-text only
     * @param driver the graph driver
     * @param searchFilter filters for every search
     * @param groupIds groups to search, or {@code null} for all
     * @param limit half the per-search limit, as upstream
     * @param maxCoroutines the concurrency limit, or {@code null} for the default
     * @param cancellationToken cancels the call
     */
    public static List<EntityNode> hybridNodeSearch(List<String> queries, List<float[]> embeddings,
            GraphDriver driver, SearchFilters searchFilter, List<String> groupIds, int limit, Integer maxCoroutines,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(queries, "queries");
        Objects.requireNonNull(embeddings, "embeddings");

        List<Supplier<List<EntityNode>>> operations = new ArrayList<>();
        for (String query : queries) {
            operations.add(() -> nodeFulltextSearch(driver, query, searchFilter, groupIds, 2 * limit));
        }
        for (float[] embedding : embeddings) {
            operations.add(() -> driver.searchOps().nodeSimilaritySearch(embedding, searchFilter, groupIds,
                    2 * limit, SearchDefaults.DEFAULT_MIN_SCORE));
        }

        List<List<EntityNode>> results = Concurrency.semaphoreGather(operations, maxCoroutines, cancellationToken);

        Map<String, EntityNode> nodeUuidMap = uuidMap(results, EntityNode::getUuid);
        List<String> rankedUuids = rrf(uuidLists(results, EntityNode::getUuid)).getUuids();
        List<EntityNode> nodes = new ArrayList<>(rankedUuids.size());
        for (String uuid : rankedUuids) {
            nodes.add(nodeUuidMap.get(uuid));
        }
        return nodes;
    }

    /**
     * {@link #hybridNodeSearch(List, List, GraphDriver, SearchFilters, List, int, Integer, CancellationToken)} with
     * all groups, {@link SearchDefaults#RELEVANT_SCHEMA_LIMIT} and the default concurrency.
     */
    public static List<EntityNode> hybridNodeSearch(List<String> queries, List<float[]> embeddings,
            GraphDriver driver, SearchFilters searchFilter) {
        return hybridNodeSearch(queries, embeddings, driver, searchFilter, null, SearchDefaults.RELEVANT_SCHEMA_LIMIT,
                null, CancellationToken.NONE);
    }

    /**
     * Entity full-text search through the driver; returns nothing when the query is too long
     * ({@link #isFulltextQueryTooLong}).
     */
    public static List<EntityNode> nodeFulltextSearch(GraphDriver driver, String query, SearchFilters searchFilter,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(driver, "driver");
        if (isFulltextQueryTooLong(query, groupIds)) {
            return new ArrayList<>();
        }
        return driver.searchOps().nodeFulltextSearch(query, searchFilter, groupIds, limit);
    }

    /**
     * Fact full-text search through the driver; returns nothing when the query is too long
     * ({@link #isFulltextQueryTooLong}).
     */
    public static List<EntityEdge> edgeFulltextSearch(GraphDriver driver, String query, SearchFilters searchFilter,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(driver, "driver");
        if (isFulltextQueryTooLong(query, groupIds)) {
            return new ArrayList<>();
        }
        return driver.searchOps().edgeFulltextSearch(query, searchFilter, groupIds, limit);
    }

    /**
     * Episode full-text search through the driver; returns nothing when the query is too long
     * ({@link #isFulltextQueryTooLong}).
     */
    public static List<EpisodicNode> episodeFulltextSearch(GraphDriver driver, String query,
            SearchFilters searchFilter, List<String> groupIds, int limit) {
        Objects.requireNonNull(driver, "driver");
        if (isFulltextQueryTooLong(query, groupIds)) {
            return new ArrayList<>();
        }
        return driver.searchOps().episodeFulltextSearch(query, searchFilter, groupIds, limit);
    }

    /**
     * Community full-text search through the driver; returns nothing when the query is too long
     * ({@link #isFulltextQueryTooLong}).
     */
    public static List<CommunityNode> communityFulltextSearch(GraphDriver driver, String query,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(driver, "driver");
        if (isFulltextQueryTooLong(query, groupIds)) {
            return new ArrayList<>();
        }
        return driver.searchOps().communityFulltextSearch(query, groupIds, limit);
    }

    /**
     * Breadth-first fact search through the driver; returns nothing when there are no origins ({@code null} or
     * empty), as upstream.
     */
    public static List<EntityEdge> edgeBfsSearch(GraphDriver driver, List<String> bfsOriginNodeUuids,
            int bfsMaxDepth, SearchFilters searchFilter, List<String> groupIds, int limit) {
        Objects.requireNonNull(driver, "driver");
        if (bfsOriginNodeUuids == null || bfsOriginNodeUuids.isEmpty()) {
            return new ArrayList<>();
        }
        return driver.searchOps().edgeBfsSearch(bfsOriginNodeUuids, bfsMaxDepth, searchFilter, groupIds, limit);
    }

    /**
     * Breadth-first entity search through the driver; returns nothing when there are no origins ({@code null} or
     * empty), as upstream.
     */
    public static List<EntityNode> nodeBfsSearch(GraphDriver driver, List<String> bfsOriginNodeUuids,
            SearchFilters searchFilter, int bfsMaxDepth, List<String> groupIds, int limit) {
        Objects.requireNonNull(driver, "driver");
        if (bfsOriginNodeUuids == null || bfsOriginNodeUuids.isEmpty()) {
            return new ArrayList<>();
        }
        return driver.searchOps().nodeBfsSearch(bfsOriginNodeUuids, searchFilter, bfsMaxDepth, groupIds, limit);
    }

    /**
     * Upstream's {@code helpers.normalize_l2}: the vector in double precision divided by its L2 norm, unless the norm
     * is zero.
     */
    public static double[] normalizeL2(float[] embedding) {
        double[] array = new double[embedding == null ? 0 : embedding.length];
        double sum = 0;
        for (int i = 0; i < array.length; i++) {
            array[i] = embedding[i];
            sum += array[i] * array[i];
        }
        double norm = Math.sqrt(sum);
        if (norm == 0) {
            return array;
        }
        for (int i = 0; i < array.length; i++) {
            array[i] /= norm;
        }
        return array;
    }

    /**
     * The dot product of two vectors.
     *
     * @throws IllegalArgumentException the vectors differ in length
     */
    public static double dot(double[] a, double[] b) {
        if (a.length != b.length) {
            throw new IllegalArgumentException("Vectors must have the same length.");
        }
        double sum = 0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    /** Upstream's {@code {x.uuid: x for result in results for x in result}}: the last object per id wins. */
    static <T> Map<String, T> uuidMap(List<? extends List<T>> results, Function<T, String> uuid) {
        Map<String, T> map = new LinkedHashMap<>();
        for (List<T> result : results) {
            for (T item : result) {
                map.put(uuid.apply(item), item);
            }
        }
        return map;
    }

    /** Each result list mapped to its ids. */
    static <T> List<List<String>> uuidLists(List<? extends List<T>> results, Function<T, String> uuid) {
        List<List<String>> lists = new ArrayList<>(results.size());
        for (List<T> result : results) {
            List<String> ids = new ArrayList<>(result.size());
            for (T item : result) {
                ids.add(uuid.apply(item));
            }
            lists.add(ids);
        }
        return lists;
    }

    // A stable descending sort by score, as Python's sort(reverse=True), then the minimum-score cut.
    private static ScoredUuids keepSortedDescending(List<String> uuids, Map<String, Double> scores, double minScore) {
        List<String> sorted = new ArrayList<>(uuids);
        sorted.sort((a, b) -> compareScores(scores.get(b), scores.get(a)));
        List<String> kept = new ArrayList<>();
        List<Double> keptScores = new ArrayList<>();
        for (String uuid : sorted) {
            double score = scores.get(uuid);
            if (score >= minScore) {
                kept.add(uuid);
                keptScores.add(score);
            }
        }
        return new ScoredUuids(kept, keptScores);
    }

    // .NET's double ordering, which graphiti-net's OrderByDescending uses: -0.0 equals 0.0 and NaN sorts lowest.
    static int compareScores(double a, double b) {
        if (a < b) {
            return -1;
        }
        if (a > b) {
            return 1;
        }
        if (a == b) {
            return 0;
        }
        return Double.isNaN(a) ? (Double.isNaN(b) ? 0 : -1) : 1;
    }

    private static <T> Map<String, float[]> collect(List<T> items, Function<T, String> uuid,
            Function<T, float[]> embedding) {
        Map<String, float[]> result = new LinkedHashMap<>();
        for (T item : items) {
            float[] vector = embedding.apply(item);
            if (vector != null) {
                result.put(uuid.apply(item), vector);
            }
        }
        return result;
    }
}
