// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import static com.tekthar.graphiti.search.SearchTracing.attrs;
import static com.tekthar.graphiti.search.SearchTracing.trace;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.SearchRerankerException;
import com.tekthar.graphiti.crossencoder.CrossEncoderClient;
import com.tekthar.graphiti.crossencoder.RankedPassage;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.embedder.EmbedderConfig;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.utils.Concurrency;
import com.tekthar.graphiti.utils.Validation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The search engine, as upstream's {@code search.py}: runs the configured search methods per scope concurrently, fuses
 * and reranks the results, and applies the limit. Blocking; {@code Graphiti} wraps it in a
 * {@link java.util.concurrent.CompletableFuture}.
 */
public final class SearchEngine {
    private SearchEngine() {
    }

    /**
     * Searches the graph with no centre node, breadth-first origins, precomputed vector or access filter, the default
     * concurrency and no cancellation.
     *
     * @see #search(GraphDriver, EmbedderClient, CrossEncoderClient, String, List, SearchConfig, SearchFilters, String,
     *     List, float[], Integer, EpisodeAccessFilter, CancellationToken)
     */
    public static SearchResults search(GraphDriver driver, EmbedderClient embedder, CrossEncoderClient crossEncoder,
            String query, List<String> groupIds, SearchConfig config, SearchFilters searchFilter) {
        return search(driver, embedder, crossEncoder, query, groupIds, config, searchFilter, null, null, null, null,
                null, CancellationToken.NONE);
    }

    /**
     * Searches the graph. Ported from upstream's {@code search()}.
     *
     * @param driver the graph driver
     * @param embedder embeds the query when a scope uses vector search or MMR and no {@code queryVector} is given
     * @param crossEncoder reranks for the cross-encoder rerankers; may be {@code null} when no scope uses one
     * @param query the query text. A blank query returns empty results.
     * @param groupIds groups to search. {@code null}, an empty list or {@code [""]} searches every group, as upstream.
     * @param config what to search and how
     * @param searchFilter filters for facts, entities and episodes
     * @param centerNodeUuid the centre node for the node-distance rerankers, or {@code null}
     * @param bfsOriginNodeUuids origins for breadth-first search. When {@code null}, breadth-first search starts from
     *     the other methods' results instead; an empty list disables it.
     * @param queryVector a precomputed query embedding; skips the embedder
     * @param maxCoroutines the concurrency limit; {@code null} uses {@link Concurrency#semaphoreLimit()}
     * @param episodeAccessFilter hides results the caller may not read, before reranking and the limit (see
     *     {@link EpisodeAccessFilter} for the rules). When set, each method fetches
     *     {@link EpisodeAccess#CANDIDATE_MULTIPLIER} times more candidates, communities are not returned, and
     *     {@link SearchResults#getNodeEpisodeUuids()} is filled. {@code null} behaves exactly as upstream.
     * @param cancellationToken cancels the search
     * @return the results per scope, best first
     * @throws com.tekthar.graphiti.GroupIdValidationException a group id contains invalid characters
     * @throws SearchRerankerException a node-distance reranker has no centre node, or a cross-encoder reranker has no
     *     cross-encoder
     */
    public static SearchResults search(GraphDriver driver, EmbedderClient embedder, CrossEncoderClient crossEncoder,
            String query, List<String> groupIds, SearchConfig config, SearchFilters searchFilter,
            String centerNodeUuid, List<String> bfsOriginNodeUuids, float[] queryVector, Integer maxCoroutines,
            EpisodeAccessFilter episodeAccessFilter, CancellationToken cancellationToken) {
        Validation.validateGroupIds(groupIds);
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(searchFilter, "searchFilter");
        CancellationToken token = CancellationToken.orNone(cancellationToken);

        if (isBlank(query)) {
            return SearchResults.empty();
        }

        float[] searchVector;
        if (needsQueryVector(config)) {
            searchVector = trace("search.embed_query_vector",
                    attrs("query.length", query.length(), "query_vector.provided", queryVector != null),
                    phase -> {
                        float[] vector = queryVector != null ? queryVector : embedQuery(embedder, query, token);
                        phase.add("query_vector.dimension", vector.length);
                        return vector;
                    });
        } else {
            searchVector = new float[EmbedderConfig.DEFAULT_EMBEDDING_DIM];
        }

        // An empty list (or [""]) means every group, as upstream.
        List<String> effectiveGroupIds = groupIds != null && !groupIds.isEmpty()
                && !(groupIds.size() == 1 && groupIds.get(0).isEmpty()) ? groupIds : null;

        return trace("search.execute_scopes",
                attrs("group_id.count", effectiveGroupIds == null ? 0 : effectiveGroupIds.size(),
                        "scope.edges", config.getEdgeConfig() != null,
                        "scope.nodes", config.getNodeConfig() != null,
                        "scope.episodes", config.getEpisodeConfig() != null,
                        "scope.communities", config.getCommunityConfig() != null,
                        "limit", config.getLimit()),
                phase -> {
                    List<Supplier<Object>> scopes = new ArrayList<>();
                    scopes.add(() -> edgeSearch(driver, crossEncoder, query, searchVector, effectiveGroupIds,
                            config.getEdgeConfig(), searchFilter, centerNodeUuid, bfsOriginNodeUuids,
                            config.getLimit(), config.getRerankerMinScore(), maxCoroutines, episodeAccessFilter,
                            token));
                    scopes.add(() -> nodeSearchCore(driver, crossEncoder, query, searchVector, effectiveGroupIds,
                            config.getNodeConfig(), searchFilter, centerNodeUuid, bfsOriginNodeUuids,
                            config.getLimit(), config.getRerankerMinScore(), maxCoroutines, episodeAccessFilter,
                            token));
                    scopes.add(() -> episodeSearch(driver, crossEncoder, query, searchVector, effectiveGroupIds,
                            config.getEpisodeConfig(), searchFilter, config.getLimit(),
                            config.getRerankerMinScore(), maxCoroutines, episodeAccessFilter, token));
                    scopes.add(() -> communitySearch(driver, crossEncoder, query, searchVector, effectiveGroupIds,
                            config.getCommunityConfig(), config.getLimit(), config.getRerankerMinScore(),
                            maxCoroutines, episodeAccessFilter, token));
                    List<Object> results = Concurrency.semaphoreGather(scopes, maxCoroutines, token);

                    @SuppressWarnings("unchecked")
                    ScoredResults<EntityEdge> edges = (ScoredResults<EntityEdge>) results.get(0);
                    NodeSearchResult nodes = (NodeSearchResult) results.get(1);
                    @SuppressWarnings("unchecked")
                    ScoredResults<EpisodicNode> episodes = (ScoredResults<EpisodicNode>) results.get(2);
                    @SuppressWarnings("unchecked")
                    ScoredResults<CommunityNode> communities = (ScoredResults<CommunityNode>) results.get(3);

                    phase.add("result.edges", edges.getItems().size(),
                            "result.nodes", nodes.nodes.size(),
                            "result.episodes", episodes.getItems().size(),
                            "result.communities", communities.getItems().size());

                    return SearchResults.builder()
                            .edges(edges.getItems())
                            .edgeRerankerScores(edges.getScores())
                            .nodes(nodes.nodes)
                            .nodeRerankerScores(nodes.scores)
                            .nodeEpisodeUuids(nodes.episodeUuids)
                            .episodes(episodes.getItems())
                            .episodeRerankerScores(episodes.getScores())
                            .communities(communities.getItems())
                            .communityRerankerScores(communities.getScores())
                            .build();
                });
    }

    /**
     * {@link #edgeSearch(GraphDriver, CrossEncoderClient, String, float[], List, EdgeSearchConfig, SearchFilters,
     * String, List, int, double, Integer, EpisodeAccessFilter, CancellationToken)} with no centre node, no origins,
     * minimum score 0, the default concurrency, no access filter and no cancellation.
     */
    public static ScoredResults<EntityEdge> edgeSearch(GraphDriver driver, CrossEncoderClient crossEncoder,
            String query, float[] queryVector, List<String> groupIds, EdgeSearchConfig config,
            SearchFilters searchFilter, int limit) {
        return edgeSearch(driver, crossEncoder, query, queryVector, groupIds, config, searchFilter, null, null, limit,
                0, null, null, CancellationToken.NONE);
    }

    /**
     * Searches facts. Ported from upstream's {@code edge_search()}. Each method fetches up to {@code 2 * limit}
     * candidates; the reranker orders them and the result is cut to {@code limit}.
     *
     * @return the facts and their reranker scores; empty when {@code config} is {@code null}
     * @throws SearchRerankerException node-distance reranking without a centre node, or cross-encoder reranking
     *     without a cross-encoder
     */
    public static ScoredResults<EntityEdge> edgeSearch(GraphDriver driver, CrossEncoderClient crossEncoder,
            String query, float[] queryVector, List<String> groupIds, EdgeSearchConfig config,
            SearchFilters searchFilter, String centerNodeUuid, List<String> bfsOriginNodeUuids, int limit,
            double rerankerMinScore, Integer maxCoroutines, EpisodeAccessFilter episodeAccessFilter,
            CancellationToken cancellationToken) {
        if (config == null) {
            return ScoredResults.empty();
        }
        Objects.requireNonNull(driver, "driver");
        CancellationToken token = CancellationToken.orNone(cancellationToken);

        return trace("search.edge_search",
                attrs("limit", limit,
                        "reranker", config.getReranker().getValue(),
                        "search_methods", edgeMethodValues(config.getSearchMethods()),
                        "bfs_origin_count", bfsOriginNodeUuids == null ? 0 : bfsOriginNodeUuids.size(),
                        "center_node_uuid.provided", centerNodeUuid != null),
                span -> {
                    int candidateLimit = candidateLimit(limit, episodeAccessFilter);
                    List<Supplier<List<EntityEdge>>> searchTasks = new ArrayList<>();
                    if (config.getSearchMethods().contains(EdgeSearchMethod.BM25)) {
                        searchTasks.add(() -> SearchUtils.edgeFulltextSearch(
                                driver, query, searchFilter, groupIds, candidateLimit));
                    }
                    if (config.getSearchMethods().contains(EdgeSearchMethod.COSINE_SIMILARITY)) {
                        searchTasks.add(() -> driver.searchOps().edgeSimilaritySearch(queryVector, null, null,
                                searchFilter, groupIds, candidateLimit, config.getSimMinScore()));
                    }
                    if (config.getSearchMethods().contains(EdgeSearchMethod.BFS)) {
                        searchTasks.add(() -> SearchUtils.edgeBfsSearch(driver, bfsOriginNodeUuids,
                                config.getBfsMaxDepth(), searchFilter, groupIds, candidateLimit));
                    }

                    List<List<EntityEdge>> searchResults = executeMethods("search.edge_search.execute_methods",
                            searchTasks, candidateLimit, maxCoroutines, token);

                    if (config.getSearchMethods().contains(EdgeSearchMethod.BFS) && bfsOriginNodeUuids == null) {
                        List<String> sourceNodeUuids = new ArrayList<>();
                        for (List<EntityEdge> result : searchResults) {
                            for (EntityEdge edge : result) {
                                sourceNodeUuids.add(edge.getSourceNodeUuid());
                            }
                        }
                        searchResults.add(trace("search.edge_search.expand_bfs",
                                attrs("origin_node_count", sourceNodeUuids.size(), "candidate_limit", candidateLimit),
                                p -> SearchUtils.edgeBfsSearch(driver, sourceNodeUuids, config.getBfsMaxDepth(),
                                        searchFilter, groupIds, candidateLimit)));
                    }

                    if (episodeAccessFilter != null) {
                        List<List<EntityEdge>> candidates = searchResults;
                        Set<String> visible = trace("search.edge_search.access_filter",
                                attrs("candidate_count", totalCount(candidates)),
                                p -> EpisodeAccess.visibleEdgeUuids(episodeAccessFilter, flatten(candidates),
                                        token));
                        searchResults = keepVisible(searchResults, edge -> visible.contains(edge.getUuid()));
                    }

                    Map<String, EntityEdge> edgeUuidMap = SearchUtils.uuidMap(searchResults, EntityEdge::getUuid);
                    List<List<String>> resultUuids = SearchUtils.uuidLists(searchResults, EntityEdge::getUuid);
                    int resultSetCount = searchResults.size();

                    ScoredUuids reranked = trace("search.edge_search.rerank",
                            attrs("candidate_count", edgeUuidMap.size(),
                                    "result_set_count", resultSetCount,
                                    "reranker", config.getReranker().getValue()),
                            p -> rerankEdges(driver, crossEncoder, query, queryVector, config, centerNodeUuid, limit,
                                    rerankerMinScore, resultUuids, edgeUuidMap, token));

                    List<EntityEdge> rerankedEdges = new ArrayList<>();
                    for (String uuid : reranked.getUuids()) {
                        rerankedEdges.add(edgeUuidMap.get(uuid));
                    }

                    if (config.getReranker() == EdgeReranker.EPISODE_MENTIONS) {
                        // Stable descending sort, as Python's sort(reverse=True).
                        rerankedEdges.sort((a, b) -> Integer.compare(b.getEpisodes().size(),
                                a.getEpisodes().size()));
                    }

                    span.add("candidate_count", edgeUuidMap.size(),
                            "reranked_count", rerankedEdges.size(),
                            "returned_count", Math.min(rerankedEdges.size(), limit));

                    return new ScoredResults<>(take(rerankedEdges, limit), take(reranked.getScores(), limit));
                });
    }

    /**
     * {@link #nodeSearch(GraphDriver, CrossEncoderClient, String, float[], List, NodeSearchConfig, SearchFilters,
     * String, List, int, double, Integer, EpisodeAccessFilter, CancellationToken)} with no centre node, no origins,
     * minimum score 0, the default concurrency, no access filter and no cancellation.
     */
    public static ScoredResults<EntityNode> nodeSearch(GraphDriver driver, CrossEncoderClient crossEncoder,
            String query, float[] queryVector, List<String> groupIds, NodeSearchConfig config,
            SearchFilters searchFilter, int limit) {
        return nodeSearch(driver, crossEncoder, query, queryVector, groupIds, config, searchFilter, null, null, limit,
                0, null, null, CancellationToken.NONE);
    }

    /**
     * Searches entities. Ported from upstream's {@code node_search()}. Each method fetches up to {@code 2 * limit}
     * candidates; the reranker orders them and the result is cut to {@code limit}.
     *
     * @return the entities and their reranker scores; empty when {@code config} is {@code null}
     * @throws SearchRerankerException node-distance reranking without a centre node, or cross-encoder reranking
     *     without a cross-encoder
     */
    public static ScoredResults<EntityNode> nodeSearch(GraphDriver driver, CrossEncoderClient crossEncoder,
            String query, float[] queryVector, List<String> groupIds, NodeSearchConfig config,
            SearchFilters searchFilter, String centerNodeUuid, List<String> bfsOriginNodeUuids, int limit,
            double rerankerMinScore, Integer maxCoroutines, EpisodeAccessFilter episodeAccessFilter,
            CancellationToken cancellationToken) {
        NodeSearchResult result = nodeSearchCore(driver, crossEncoder, query, queryVector, groupIds, config,
                searchFilter, centerNodeUuid, bfsOriginNodeUuids, limit, rerankerMinScore, maxCoroutines,
                episodeAccessFilter, CancellationToken.orNone(cancellationToken));
        return new ScoredResults<>(result.nodes, result.scores);
    }

    /** Node search that also returns, when a filter is set, the readable episodes behind each returned entity. */
    private static NodeSearchResult nodeSearchCore(GraphDriver driver, CrossEncoderClient crossEncoder, String query,
            float[] queryVector, List<String> groupIds, NodeSearchConfig config, SearchFilters searchFilter,
            String centerNodeUuid, List<String> bfsOriginNodeUuids, int limit, double rerankerMinScore,
            Integer maxCoroutines, EpisodeAccessFilter episodeAccessFilter, CancellationToken token) {
        if (config == null) {
            return new NodeSearchResult(Collections.<EntityNode>emptyList(), Collections.<Double>emptyList(),
                    episodeAccessFilter == null ? null : new LinkedHashMap<String, List<String>>());
        }
        Objects.requireNonNull(driver, "driver");

        return trace("search.node_search",
                attrs("limit", limit,
                        "reranker", config.getReranker().getValue(),
                        "search_methods", nodeMethodValues(config.getSearchMethods()),
                        "bfs_origin_count", bfsOriginNodeUuids == null ? 0 : bfsOriginNodeUuids.size(),
                        "center_node_uuid.provided", centerNodeUuid != null),
                span -> {
                    int candidateLimit = candidateLimit(limit, episodeAccessFilter);
                    List<Supplier<List<EntityNode>>> searchTasks = new ArrayList<>();
                    if (config.getSearchMethods().contains(NodeSearchMethod.BM25)) {
                        searchTasks.add(() -> SearchUtils.nodeFulltextSearch(
                                driver, query, searchFilter, groupIds, candidateLimit));
                    }
                    if (config.getSearchMethods().contains(NodeSearchMethod.COSINE_SIMILARITY)) {
                        searchTasks.add(() -> driver.searchOps().nodeSimilaritySearch(queryVector, searchFilter,
                                groupIds, candidateLimit, config.getSimMinScore()));
                    }
                    if (config.getSearchMethods().contains(NodeSearchMethod.BFS)) {
                        searchTasks.add(() -> SearchUtils.nodeBfsSearch(driver, bfsOriginNodeUuids, searchFilter,
                                config.getBfsMaxDepth(), groupIds, candidateLimit));
                    }

                    List<List<EntityNode>> searchResults = executeMethods("search.node_search.execute_methods",
                            searchTasks, candidateLimit, maxCoroutines, token);

                    if (config.getSearchMethods().contains(NodeSearchMethod.BFS) && bfsOriginNodeUuids == null) {
                        List<String> originNodeUuids = new ArrayList<>();
                        for (List<EntityNode> result : searchResults) {
                            for (EntityNode node : result) {
                                originNodeUuids.add(node.getUuid());
                            }
                        }
                        searchResults.add(trace("search.node_search.expand_bfs",
                                attrs("origin_node_count", originNodeUuids.size(), "candidate_limit", candidateLimit),
                                p -> SearchUtils.nodeBfsSearch(driver, originNodeUuids, searchFilter,
                                        config.getBfsMaxDepth(), groupIds, candidateLimit)));
                    }

                    Map<String, List<String>> visibleNodes = null;
                    if (episodeAccessFilter != null) {
                        List<List<EntityNode>> candidates = searchResults;
                        Map<String, List<String>> visible = trace("search.node_search.access_filter",
                                attrs("candidate_count", totalCount(candidates)),
                                p -> EpisodeAccess.visibleNodes(driver, episodeAccessFilter, flatten(candidates),
                                        maxCoroutines, token));
                        visibleNodes = visible;
                        searchResults = keepVisible(searchResults, node -> visible.containsKey(node.getUuid()));
                    }

                    List<List<String>> resultUuids = SearchUtils.uuidLists(searchResults, EntityNode::getUuid);
                    Map<String, EntityNode> nodeUuidMap = SearchUtils.uuidMap(searchResults, EntityNode::getUuid);
                    int resultSetCount = searchResults.size();
                    Map<String, Integer> mentionCounts = null;
                    if (visibleNodes != null) {
                        mentionCounts = new LinkedHashMap<>();
                        for (Map.Entry<String, List<String>> entry : visibleNodes.entrySet()) {
                            mentionCounts.put(entry.getKey(), entry.getValue().size());
                        }
                    }
                    Map<String, Integer> counts = mentionCounts;

                    ScoredUuids reranked = trace("search.node_search.rerank",
                            attrs("candidate_count", nodeUuidMap.size(),
                                    "result_set_count", resultSetCount,
                                    "reranker", config.getReranker().getValue()),
                            p -> rerankNodes(driver, crossEncoder, query, queryVector, config, centerNodeUuid,
                                    rerankerMinScore, resultUuids, nodeUuidMap, counts, token));

                    List<EntityNode> rerankedNodes = new ArrayList<>();
                    for (String uuid : reranked.getUuids()) {
                        rerankedNodes.add(nodeUuidMap.get(uuid));
                    }

                    span.add("candidate_count", nodeUuidMap.size(),
                            "reranked_count", rerankedNodes.size(),
                            "returned_count", Math.min(rerankedNodes.size(), limit));

                    List<EntityNode> returned = take(rerankedNodes, limit);
                    Map<String, List<String>> episodeUuids = null;
                    if (visibleNodes != null) {
                        episodeUuids = new LinkedHashMap<>();
                        for (EntityNode node : returned) {
                            if (!episodeUuids.containsKey(node.getUuid())) {
                                episodeUuids.put(node.getUuid(), visibleNodes.get(node.getUuid()));
                            }
                        }
                    }
                    return new NodeSearchResult(returned, take(reranked.getScores(), limit), episodeUuids);
                });
    }

    /**
     * Searches episodes. Ported from upstream's {@code episode_search()}: full-text search for up to {@code 2 * limit}
     * candidates, then RRF or the cross-encoder (over the top {@code limit} only, as upstream).
     *
     * @return the episodes and their reranker scores; empty when {@code config} is {@code null}
     * @throws SearchRerankerException cross-encoder reranking without a cross-encoder
     */
    public static ScoredResults<EpisodicNode> episodeSearch(GraphDriver driver, CrossEncoderClient crossEncoder,
            String query, float[] queryVector, List<String> groupIds, EpisodeSearchConfig config,
            SearchFilters searchFilter, int limit, double rerankerMinScore, Integer maxCoroutines,
            EpisodeAccessFilter episodeAccessFilter, CancellationToken cancellationToken) {
        if (config == null) {
            return ScoredResults.empty();
        }
        Objects.requireNonNull(driver, "driver");
        CancellationToken token = CancellationToken.orNone(cancellationToken);

        return trace("search.episode_search",
                attrs("limit", limit,
                        "reranker", config.getReranker().getValue(),
                        "search_methods", episodeMethodValues(config.getSearchMethods())),
                span -> {
                    int candidateLimit = candidateLimit(limit, episodeAccessFilter);
                    List<List<EpisodicNode>> searchResults = trace("search.episode_search.execute_methods",
                            attrs("candidate_limit", candidateLimit),
                            p -> {
                                List<Supplier<List<EpisodicNode>>> tasks = new ArrayList<>();
                                tasks.add(() -> SearchUtils.episodeFulltextSearch(
                                        driver, query, searchFilter, groupIds, candidateLimit));
                                return new ArrayList<>(Concurrency.semaphoreGather(tasks, maxCoroutines, token));
                            });

                    if (episodeAccessFilter != null) {
                        List<List<EpisodicNode>> candidates = searchResults;
                        List<EpisodicNode> readable = trace("search.episode_search.access_filter",
                                attrs("candidate_count", totalCount(candidates)),
                                p -> EpisodeAccess.filterEpisodes(episodeAccessFilter, flatten(candidates), token));
                        Set<String> readableUuids = new HashSet<>();
                        for (EpisodicNode episode : readable) {
                            readableUuids.add(episode.getUuid());
                        }
                        searchResults = keepVisible(searchResults,
                                episode -> readableUuids.contains(episode.getUuid()));
                    }

                    List<List<String>> resultUuids = SearchUtils.uuidLists(searchResults, EpisodicNode::getUuid);
                    Map<String, EpisodicNode> episodeUuidMap =
                            SearchUtils.uuidMap(searchResults, EpisodicNode::getUuid);
                    int resultSetCount = searchResults.size();

                    ScoredUuids reranked = trace("search.episode_search.rerank",
                            attrs("candidate_count", episodeUuidMap.size(),
                                    "result_set_count", resultSetCount,
                                    "reranker", config.getReranker().getValue()),
                            p -> {
                                switch (config.getReranker()) {
                                    case RRF:
                                        return SearchUtils.rrf(resultUuids, rerankerMinScore);
                                    case CROSS_ENCODER: {
                                        ScoredUuids rrf = trace("search.episode_search.seed_rrf",
                                                attrs("result_set_count", resultSetCount),
                                                q -> SearchUtils.rrf(resultUuids, rerankerMinScore));
                                        List<String[]> candidates = new ArrayList<>();
                                        for (String uuid : take(rrf.getUuids(), limit)) {
                                            EpisodicNode episode = episodeUuidMap.get(uuid);
                                            candidates.add(new String[] {episode.getContent(), episode.getUuid()});
                                        }
                                        return crossEncoderRank("search.episode_search.cross_encoder_rank",
                                                crossEncoder, query, candidates, rerankerMinScore, token);
                                    }
                                    default:
                                        return ScoredUuids.empty();
                                }
                            });

                    List<EpisodicNode> rerankedEpisodes = new ArrayList<>();
                    for (String uuid : reranked.getUuids()) {
                        rerankedEpisodes.add(episodeUuidMap.get(uuid));
                    }
                    span.add("candidate_count", episodeUuidMap.size(),
                            "reranked_count", rerankedEpisodes.size(),
                            "returned_count", Math.min(rerankedEpisodes.size(), limit));

                    return new ScoredResults<>(take(rerankedEpisodes, limit), take(reranked.getScores(), limit));
                });
    }

    /**
     * Searches communities. Ported from upstream's {@code community_search()}: as upstream, full-text and vector
     * search always both run (whatever {@link CommunitySearchConfig#getSearchMethods()} holds), each for up to
     * {@code 2 * limit} candidates.
     *
     * @return the communities and their reranker scores; empty when {@code config} is {@code null} or an
     *     {@code episodeAccessFilter} is set (communities aggregate entities the caller may not see)
     * @throws SearchRerankerException cross-encoder reranking without a cross-encoder
     */
    public static ScoredResults<CommunityNode> communitySearch(GraphDriver driver, CrossEncoderClient crossEncoder,
            String query, float[] queryVector, List<String> groupIds, CommunitySearchConfig config, int limit,
            double rerankerMinScore, Integer maxCoroutines, EpisodeAccessFilter episodeAccessFilter,
            CancellationToken cancellationToken) {
        if (config == null || episodeAccessFilter != null) {
            return ScoredResults.empty();
        }
        Objects.requireNonNull(driver, "driver");
        CancellationToken token = CancellationToken.orNone(cancellationToken);

        return trace("search.community_search",
                attrs("limit", limit,
                        "reranker", config.getReranker().getValue(),
                        "search_methods", communityMethodValues(config.getSearchMethods())),
                span -> {
                    int candidateLimit = 2 * limit;
                    List<List<CommunityNode>> searchResults = trace("search.community_search.execute_methods",
                            attrs("candidate_limit", candidateLimit),
                            p -> {
                                List<Supplier<List<CommunityNode>>> tasks = new ArrayList<>();
                                tasks.add(() -> SearchUtils.communityFulltextSearch(
                                        driver, query, groupIds, candidateLimit));
                                tasks.add(() -> driver.searchOps().communitySimilaritySearch(
                                        queryVector, groupIds, candidateLimit, config.getSimMinScore()));
                                return new ArrayList<>(Concurrency.semaphoreGather(tasks, maxCoroutines, token));
                            });

                    List<List<String>> resultUuids = SearchUtils.uuidLists(searchResults, CommunityNode::getUuid);
                    Map<String, CommunityNode> communityUuidMap =
                            SearchUtils.uuidMap(searchResults, CommunityNode::getUuid);

                    ScoredUuids reranked = trace("search.community_search.rerank",
                            attrs("candidate_count", communityUuidMap.size(),
                                    "result_set_count", searchResults.size(),
                                    "reranker", config.getReranker().getValue()),
                            p -> {
                                switch (config.getReranker()) {
                                    case RRF:
                                        return SearchUtils.rrf(resultUuids, rerankerMinScore);
                                    case MMR: {
                                        Map<String, float[]> vectors = trace(
                                                "search.community_search.load_embeddings",
                                                attrs("candidate_count", communityUuidMap.size()),
                                                q -> SearchUtils.getEmbeddingsForCommunities(driver,
                                                        new ArrayList<>(communityUuidMap.values())));
                                        return trace("search.community_search.compute_mmr",
                                                attrs("candidate_count", vectors.size()),
                                                q -> SearchUtils.maximalMarginalRelevance(queryVector, vectors,
                                                        config.getMmrLambda(), rerankerMinScore));
                                    }
                                    case CROSS_ENCODER: {
                                        List<String[]> candidates = new ArrayList<>();
                                        for (CommunityNode community : flatten(searchResults)) {
                                            candidates.add(new String[] {community.getName(), community.getUuid()});
                                        }
                                        return crossEncoderRank("search.community_search.cross_encoder_rank",
                                                crossEncoder, query, candidates, rerankerMinScore, token);
                                    }
                                    default:
                                        return ScoredUuids.empty();
                                }
                            });

                    List<CommunityNode> rerankedCommunities = new ArrayList<>();
                    for (String uuid : reranked.getUuids()) {
                        rerankedCommunities.add(communityUuidMap.get(uuid));
                    }
                    span.add("candidate_count", communityUuidMap.size(),
                            "reranked_count", rerankedCommunities.size(),
                            "returned_count", Math.min(rerankedCommunities.size(), limit));

                    return new ScoredResults<>(take(rerankedCommunities, limit), take(reranked.getScores(), limit));
                });
    }

    private static ScoredUuids rerankEdges(GraphDriver driver, CrossEncoderClient crossEncoder, String query,
            float[] queryVector, EdgeSearchConfig config, String centerNodeUuid, int limit, double rerankerMinScore,
            List<List<String>> resultUuids, Map<String, EntityEdge> edgeUuidMap, CancellationToken token) {
        switch (config.getReranker()) {
            case RRF:
            case EPISODE_MENTIONS:
                return SearchUtils.rrf(resultUuids, rerankerMinScore);

            case MMR: {
                Map<String, float[]> vectors = trace("search.edge_search.load_embeddings",
                        attrs("candidate_count", edgeUuidMap.size()),
                        p -> SearchUtils.getEmbeddingsForEdges(driver, new ArrayList<>(edgeUuidMap.values())));
                return trace("search.edge_search.compute_mmr",
                        attrs("candidate_count", vectors.size()),
                        p -> SearchUtils.maximalMarginalRelevance(queryVector, vectors, config.getMmrLambda(),
                                rerankerMinScore));
            }

            case CROSS_ENCODER: {
                // RRF shortlist of 2 * limit candidates, so every method's top hits reach the cross-encoder.
                ScoredUuids rrf = SearchUtils.rrf(resultUuids, rerankerMinScore);
                List<String[]> candidates = new ArrayList<>();
                for (String uuid : take(rrf.getUuids(), 2 * limit)) {
                    EntityEdge edge = edgeUuidMap.get(uuid);
                    candidates.add(new String[] {edge.getFact(), edge.getUuid()});
                }
                return crossEncoderRank("search.edge_search.cross_encoder_rank", crossEncoder, query, candidates,
                        rerankerMinScore, token);
            }

            case NODE_DISTANCE: {
                if (centerNodeUuid == null) {
                    throw new SearchRerankerException("No center node provided for Node Distance reranker");
                }
                ScoredUuids sorted = trace("search.edge_search.seed_rrf",
                        attrs("result_set_count", resultUuids.size()),
                        p -> SearchUtils.rrf(resultUuids, rerankerMinScore));

                Map<String, List<String>> sourceToEdgeUuids = new LinkedHashMap<>();
                List<String> sourceUuids = new ArrayList<>();
                for (String uuid : sorted.getUuids()) {
                    EntityEdge edge = edgeUuidMap.get(uuid);
                    List<String> list = sourceToEdgeUuids.get(edge.getSourceNodeUuid());
                    if (list == null) {
                        list = new ArrayList<>();
                        sourceToEdgeUuids.put(edge.getSourceNodeUuid(), list);
                        sourceUuids.add(edge.getSourceNodeUuid());
                    }
                    list.add(edge.getUuid());
                }

                ScoredUuids rerankedNodes = trace("search.edge_search.node_distance_rank",
                        attrs("source_node_count", sourceUuids.size(), "center_node_uuid.provided", true),
                        p -> SearchUtils.nodeDistanceReranker(driver, sourceUuids, centerNodeUuid,
                                rerankerMinScore));

                List<String> rerankedUuids = new ArrayList<>();
                for (String nodeUuid : rerankedNodes.getUuids()) {
                    // Upstream's defaultdict yields an empty list for the centre node when it is not a source.
                    List<String> edgeUuids = sourceToEdgeUuids.get(nodeUuid);
                    if (edgeUuids != null) {
                        rerankedUuids.addAll(edgeUuids);
                    }
                }
                // As upstream, the scores are per source node, not per edge.
                return new ScoredUuids(rerankedUuids, rerankedNodes.getScores());
            }

            default:
                return ScoredUuids.empty();
        }
    }

    private static ScoredUuids rerankNodes(GraphDriver driver, CrossEncoderClient crossEncoder, String query,
            float[] queryVector, NodeSearchConfig config, String centerNodeUuid, double rerankerMinScore,
            List<List<String>> resultUuids, Map<String, EntityNode> nodeUuidMap, Map<String, Integer> mentionCounts,
            CancellationToken token) {
        switch (config.getReranker()) {
            case RRF:
                return SearchUtils.rrf(resultUuids, rerankerMinScore);

            case MMR: {
                Map<String, float[]> vectors = trace("search.node_search.load_embeddings",
                        attrs("candidate_count", nodeUuidMap.size()),
                        p -> SearchUtils.getEmbeddingsForNodes(driver, new ArrayList<>(nodeUuidMap.values())));
                return trace("search.node_search.compute_mmr",
                        attrs("candidate_count", vectors.size()),
                        p -> SearchUtils.maximalMarginalRelevance(queryVector, vectors, config.getMmrLambda(),
                                rerankerMinScore));
            }

            case CROSS_ENCODER: {
                List<String[]> candidates = new ArrayList<>();
                for (EntityNode node : nodeUuidMap.values()) {
                    candidates.add(new String[] {node.getName(), node.getUuid()});
                }
                return crossEncoderRank("search.node_search.cross_encoder_rank", crossEncoder, query, candidates,
                        rerankerMinScore, token);
            }

            case EPISODE_MENTIONS:
                return trace("search.node_search.episode_mentions_rank",
                        attrs("candidate_count", nodeUuidMap.size()),
                        p -> SearchUtils.episodeMentionsReranker(driver, resultUuids, rerankerMinScore,
                                mentionCounts));

            case NODE_DISTANCE: {
                if (centerNodeUuid == null) {
                    throw new SearchRerankerException("No center node provided for Node Distance reranker");
                }
                ScoredUuids seeded = trace("search.node_search.seed_rrf",
                        attrs("result_set_count", resultUuids.size()),
                        p -> SearchUtils.rrf(resultUuids, rerankerMinScore));
                return trace("search.node_search.node_distance_rank",
                        attrs("source_node_count", seeded.getUuids().size(), "center_node_uuid.provided", true),
                        p -> SearchUtils.nodeDistanceReranker(driver, seeded.getUuids(), centerNodeUuid,
                                rerankerMinScore));
            }

            default:
                return ScoredUuids.empty();
        }
    }

    /**
     * Upstream's cross-encoder step: {@code {passage: uuid}} (a repeated passage keeps its first position and its last
     * id), rank the passages, keep those scoring at least the minimum.
     *
     * @param candidates pairs of passage and id
     */
    private static ScoredUuids crossEncoderRank(String spanName, CrossEncoderClient crossEncoder, String query,
            List<String[]> candidates, double rerankerMinScore, CancellationToken token) {
        if (crossEncoder == null) {
            throw new SearchRerankerException("No cross encoder provided for Cross Encoder reranker");
        }
        Map<String, String> passageToUuid = new LinkedHashMap<>();
        for (String[] candidate : candidates) {
            passageToUuid.put(candidate[0], candidate[1]);
        }
        List<String> passages = new ArrayList<>(passageToUuid.keySet());

        List<RankedPassage> ranked = trace(spanName, attrs("candidate_count", passages.size()),
                p -> crossEncoder.rank(query, passages, token));

        List<String> uuids = new ArrayList<>();
        List<Double> scores = new ArrayList<>();
        for (RankedPassage item : ranked) {
            if (item.getScore() >= rerankerMinScore) {
                uuids.add(passageToUuid.get(item.getPassage()));
                scores.add(item.getScore());
            }
        }
        return new ScoredUuids(uuids, scores);
    }

    private static <T> List<List<T>> executeMethods(String spanName, List<Supplier<List<T>>> searchTasks,
            int candidateLimit, Integer maxCoroutines, CancellationToken token) {
        if (searchTasks.isEmpty()) {
            return new ArrayList<>();
        }
        return trace(spanName, attrs("method_count", searchTasks.size(), "candidate_limit", candidateLimit),
                phase -> {
                    List<List<T>> results = new ArrayList<>(
                            Concurrency.semaphoreGather(searchTasks, maxCoroutines, token));
                    int nonEmpty = 0;
                    for (List<T> result : results) {
                        if (!result.isEmpty()) {
                            nonEmpty++;
                        }
                    }
                    phase.add("result_set_count", results.size(), "non_empty_result_sets", nonEmpty);
                    return results;
                });
    }

    private static int candidateLimit(int limit, EpisodeAccessFilter episodeAccessFilter) {
        return episodeAccessFilter == null ? 2 * limit : 2 * limit * EpisodeAccess.CANDIDATE_MULTIPLIER;
    }

    // Drops hidden candidates from each ranking; the rankings close up, so rerankers see only the visible set.
    private static <T> List<List<T>> keepVisible(List<List<T>> results, Predicate<T> isVisible) {
        List<List<T>> kept = new ArrayList<>(results.size());
        for (List<T> result : results) {
            List<T> visible = new ArrayList<>();
            for (T item : result) {
                if (isVisible.test(item)) {
                    visible.add(item);
                }
            }
            kept.add(visible);
        }
        return kept;
    }

    private static <T> List<T> flatten(List<List<T>> results) {
        List<T> all = new ArrayList<>();
        for (List<T> result : results) {
            all.addAll(result);
        }
        return all;
    }

    private static <T> int totalCount(List<List<T>> results) {
        int count = 0;
        for (List<T> result : results) {
            count += result.size();
        }
        return count;
    }

    private static <T> List<T> take(List<T> list, int count) {
        return new ArrayList<>(list.subList(0, Math.max(0, Math.min(count, list.size()))));
    }

    private static boolean needsQueryVector(SearchConfig config) {
        EdgeSearchConfig edge = config.getEdgeConfig();
        NodeSearchConfig node = config.getNodeConfig();
        CommunitySearchConfig community = config.getCommunityConfig();
        return (edge != null && (edge.getSearchMethods().contains(EdgeSearchMethod.COSINE_SIMILARITY)
                        || edge.getReranker() == EdgeReranker.MMR))
                || (node != null && (node.getSearchMethods().contains(NodeSearchMethod.COSINE_SIMILARITY)
                        || node.getReranker() == NodeReranker.MMR))
                || (community != null && (community.getSearchMethods().contains(CommunitySearchMethod.COSINE_SIMILARITY)
                        || community.getReranker() == CommunityReranker.MMR));
    }

    private static float[] embedQuery(EmbedderClient embedder, String query, CancellationToken token) {
        Objects.requireNonNull(embedder, "embedder");
        return embedder.create(query.replace('\n', ' '), token);
    }

    // Python's str.strip() == '' (and .NET's IsNullOrWhiteSpace): every character is Unicode whitespace.
    private static boolean isBlank(String query) {
        for (int i = 0; i < query.length(); i++) {
            char c = query.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) {
                return false;
            }
        }
        return true;
    }

    private static String[] edgeMethodValues(List<EdgeSearchMethod> methods) {
        return values(methods, EdgeSearchMethod::getValue);
    }

    private static String[] nodeMethodValues(List<NodeSearchMethod> methods) {
        return values(methods, NodeSearchMethod::getValue);
    }

    private static String[] episodeMethodValues(List<EpisodeSearchMethod> methods) {
        return values(methods, EpisodeSearchMethod::getValue);
    }

    private static String[] communityMethodValues(List<CommunitySearchMethod> methods) {
        return values(methods, CommunitySearchMethod::getValue);
    }

    private static <E> String[] values(List<E> methods, Function<E, String> value) {
        String[] result = new String[methods.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = value.apply(methods.get(i));
        }
        return result;
    }

    private static final class NodeSearchResult {
        final List<EntityNode> nodes;
        final List<Double> scores;
        final Map<String, List<String>> episodeUuids;

        NodeSearchResult(List<EntityNode> nodes, List<Double> scores, Map<String, List<String>> episodeUuids) {
            this.nodes = nodes;
            this.scores = scores;
            this.episodeUuids = episodeUuids;
        }
    }
}
