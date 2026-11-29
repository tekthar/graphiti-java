// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/bulk_utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.LLMUtils;
import com.tekthar.graphiti.maintenance.DedupHelpers.DedupCandidateIndexes;
import com.tekthar.graphiti.maintenance.DedupHelpers.DedupResolutionState;
import com.tekthar.graphiti.models.Edge;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.PythonText;
import com.tekthar.graphiti.search.SearchUtils;
import com.tekthar.graphiti.utils.Concurrency;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Helpers for bulk ingestion and for re-pointing edges after deduplication. */
public final class BulkUtils {
    /** Upstream {@code CHUNK_SIZE}. */
    public static final int CHUNK_SIZE = 10;

    private static final double EDGE_DEDUPE_MIN_SCORE = 0.6;

    private BulkUtils() {
    }

    /** An episode with its previous episodes (upstream's {@code (episode, previous_episodes)} tuple). */
    public static final class EpisodeTuple {
        private final EpisodicNode episode;
        private final List<EpisodicNode> previousEpisodes;

        public EpisodeTuple(EpisodicNode episode, List<EpisodicNode> previousEpisodes) {
            this.episode = Objects.requireNonNull(episode, "episode");
            this.previousEpisodes = Objects.requireNonNull(previousEpisodes, "previousEpisodes");
        }

        /** The episode. */
        public EpisodicNode getEpisode() {
            return episode;
        }

        /** Its previous episodes. */
        public List<EpisodicNode> getPreviousEpisodes() {
            return previousEpisodes;
        }
    }

    /** The entities and the facts of each episode of a batch, in input order. */
    public static final class ExtractedBulk {
        private final List<List<EntityNode>> nodes;
        private final List<List<EntityEdge>> edges;

        public ExtractedBulk(List<List<EntityNode>> nodes, List<List<EntityEdge>> edges) {
            this.nodes = nodes;
            this.edges = edges;
        }

        /** Each episode's entities. */
        public List<List<EntityNode>> getNodes() {
            return nodes;
        }

        /** Each episode's facts. */
        public List<List<EntityEdge>> getEdges() {
            return edges;
        }
    }

    /** The outcome of {@link #dedupeNodesBulk}. */
    public static final class DedupedNodes {
        private final Map<String, List<EntityNode>> nodesByEpisode;
        private final Map<String, String> uuidMap;

        public DedupedNodes(Map<String, List<EntityNode>> nodesByEpisode, Map<String, String> uuidMap) {
            this.nodesByEpisode = nodesByEpisode;
            this.uuidMap = uuidMap;
        }

        /** The canonical entities of each episode, by episode id, each entity once. */
        public Map<String, List<EntityNode>> getNodesByEpisode() {
            return nodesByEpisode;
        }

        /** Every id mapped to its canonical id, for re-pointing facts. */
        public Map<String, String> getUuidMap() {
            return uuidMap;
        }
    }

    /**
     * Collapses alias to canonical chains while keeping their direction (upstream {@code _build_directed_uuid_map}).
     * The pairs are directed mappings found during node deduplication. A union-find with path compression makes every
     * source resolve to its final canonical target, whatever the ids' lexicographic order.
     *
     * @param pairs (alias, canonical) pairs
     * @return every id seen, mapped to its canonical id (canonical ids map to themselves)
     */
    public static Map<String, String> buildDirectedUuidMap(Collection<? extends Map.Entry<String, String>> pairs) {
        Objects.requireNonNull(pairs, "pairs");
        Map<String, String> parent = new LinkedHashMap<>();
        for (Map.Entry<String, String> pair : pairs) {
            parent.putIfAbsent(pair.getKey(), pair.getKey());
            parent.putIfAbsent(pair.getValue(), pair.getValue());
            parent.put(find(parent, pair.getKey()), find(parent, pair.getValue()));
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String uuid : new ArrayList<>(parent.keySet())) {
            result.put(uuid, find(parent, uuid));
        }
        return result;
    }

    private static String find(Map<String, String> parent, String uuid) {
        parent.putIfAbsent(uuid, uuid);
        String root = uuid;
        while (!parent.get(root).equals(root)) {
            root = parent.get(root);
        }
        while (!parent.get(uuid).equals(root)) {
            String next = parent.get(uuid);
            parent.put(uuid, root);
            uuid = next;
        }
        return root;
    }

    /**
     * Groups ids joined by duplicate pairs and maps each to the lexicographically smallest id in its group (upstream
     * {@code compress_uuid_map}). Direction is ignored.
     *
     * @param duplicatePairs pairs of ids that are duplicates of each other
     * @return every id in a pair, mapped to its group's smallest id (by code point, as Python compares strings)
     */
    public static Map<String, String> compressUuidMap(Collection<? extends Map.Entry<String, String>> duplicatePairs) {
        Objects.requireNonNull(duplicatePairs, "duplicatePairs");
        Set<String> allUuids = new LinkedHashSet<>();
        for (Map.Entry<String, String> pair : duplicatePairs) {
            allUuids.add(pair.getKey());
            allUuids.add(pair.getValue());
        }
        UnionFind unionFind = new UnionFind(allUuids);
        for (Map.Entry<String, String> pair : duplicatePairs) {
            unionFind.union(pair.getKey(), pair.getValue());
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String uuid : allUuids) {
            result.put(uuid, unionFind.find(uuid));
        }
        return result;
    }

    /**
     * Re-points edge endpoints through {@code uuidMap}, in place, and drops edges that collapse onto one node
     * (upstream {@code resolve_edge_pointers}).
     *
     * <p>An edge whose two endpoints were different before remapping and are the same after it is left out of the
     * result: deduplication can map an endpoint onto the edge's other endpoint. Edges extracted as self-references
     * (source already equal to target) are kept. Use the returned list, not the input.
     *
     * @param edges the edges to re-point
     * @param uuidMap old id to new id; ids not in the map stay
     * @return the surviving edges, in input order
     */
    public static <E extends Edge> List<E> resolveEdgePointers(List<E> edges, Map<String, String> uuidMap) {
        Objects.requireNonNull(edges, "edges");
        Objects.requireNonNull(uuidMap, "uuidMap");
        List<E> surviving = new ArrayList<>();
        for (E edge : edges) {
            String sourceUuid = edge.getSourceNodeUuid();
            String targetUuid = edge.getTargetNodeUuid();
            edge.setSourceNodeUuid(uuidMap.getOrDefault(sourceUuid, sourceUuid));
            edge.setTargetNodeUuid(uuidMap.getOrDefault(targetUuid, targetUuid));
            if (!sourceUuid.equals(targetUuid) && edge.getSourceNodeUuid().equals(edge.getTargetNodeUuid())) {
                continue;
            }
            surviving.add(edge);
        }
        return surviving;
    }

    /**
     * Fetches each episode's previous episodes (the last {@link GraphDataOperations#EPISODE_WINDOW_LEN} valid at or
     * before it, in its group), concurrently (upstream {@code retrieve_previous_episodes_bulk}).
     *
     * @return each episode with its previous episodes, in input order
     */
    public static List<EpisodeTuple> retrievePreviousEpisodesBulk(GraphDriver driver, List<EpisodicNode> episodes,
            Integer maxCoroutines, CancellationToken cancellationToken) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(episodes, "episodes");
        List<Supplier<List<EpisodicNode>>> lookups = new ArrayList<>();
        for (EpisodicNode episode : episodes) {
            lookups.add(() -> GraphDataOperations.retrieveEpisodes(driver, episode.getValidAt(),
                    GraphDataOperations.EPISODE_WINDOW_LEN, Collections.singletonList(episode.getGroupId()), null,
                    null));
        }
        List<List<EpisodicNode>> previous = Concurrency.semaphoreGather(lookups, maxCoroutines, cancellationToken);
        List<EpisodeTuple> result = new ArrayList<>();
        for (int i = 0; i < episodes.size(); i++) {
            result.add(new EpisodeTuple(episodes.get(i), previous.get(i)));
        }
        return result;
    }

    /**
     * Embeds entity names and facts that have no embedding yet, then saves episodes, episodic edges, entities and
     * facts in one driver call (upstream {@code add_nodes_and_edges_bulk} / {@code add_nodes_and_edges_bulk_tx}).
     * Names and facts are embedded one at a time, newlines replaced by spaces, as upstream's
     * {@code generate_name_embedding} and {@code generate_embedding}.
     */
    public static void addNodesAndEdgesBulk(GraphDriver driver, List<EpisodicNode> episodicNodes,
            List<EpisodicEdge> episodicEdges, List<EntityNode> entityNodes, List<EntityEdge> entityEdges,
            EmbedderClient embedder, CancellationToken cancellationToken) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(episodicNodes, "episodicNodes");
        Objects.requireNonNull(episodicEdges, "episodicEdges");
        Objects.requireNonNull(entityNodes, "entityNodes");
        Objects.requireNonNull(entityEdges, "entityEdges");
        Objects.requireNonNull(embedder, "embedder");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        for (EntityNode node : entityNodes) {
            if (node.getNameEmbedding() == null) {
                node.setNameEmbedding(LLMUtils.generateEmbedding(embedder, node.getName(), token));
            }
        }
        for (EntityEdge edge : entityEdges) {
            if (edge.getFactEmbedding() == null) {
                edge.setFactEmbedding(LLMUtils.generateEmbedding(embedder, edge.getFact(), token));
            }
        }
        driver.addNodesAndEdgesBulk(episodicNodes, episodicEdges, entityNodes, entityEdges);
    }

    /**
     * Extracts entities and facts from every episode of a batch, concurrently (upstream
     * {@code extract_nodes_and_edges_bulk}).
     *
     * <p>With {@code useCombinedExtraction} each episode gets one {@link CombinedExtractionOperations} call. Otherwise
     * entities are extracted for every episode with {@link NodeOperations#extractNodes}, then facts with
     * {@link EdgeOperations#extractEdges}.
     *
     * @param clients the services
     * @param episodeTuples each episode with its previous episodes
     * @param edgeTypeMap which custom edge types may join which entity labels
     * @param entityTypes custom entity types by name, or {@code null}
     * @param excludedEntityTypes entity type names not to extract, or {@code null}
     * @param edgeTypes custom edge types by name, or {@code null}
     * @param customExtractionInstructions extra instructions for the prompts, or {@code null}
     * @param useCombinedExtraction one combined LLM call per episode (upstream's default), or separate entity and fact
     *     calls
     * @param strictEdgeTypes keep only facts of a custom edge type
     * @param cancellationToken cancels the calls
     * @return the entities and the facts of each episode, in input order
     */
    public static ExtractedBulk extractNodesAndEdgesBulk(GraphitiClients clients, List<EpisodeTuple> episodeTuples,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, Map<String, Class<?>> entityTypes,
            List<String> excludedEntityTypes, Map<String, Class<?>> edgeTypes, String customExtractionInstructions,
            boolean useCombinedExtraction, boolean strictEdgeTypes, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(episodeTuples, "episodeTuples");
        Objects.requireNonNull(edgeTypeMap, "edgeTypeMap");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        if (useCombinedExtraction) {
            List<Supplier<CombinedExtractionOperations.ExtractedNodesAndEdges>> extractions = new ArrayList<>();
            for (EpisodeTuple tuple : episodeTuples) {
                extractions.add(() -> CombinedExtractionOperations.extractNodesAndEdges(clients, tuple.getEpisode(),
                        tuple.getPreviousEpisodes(), entityTypes, excludedEntityTypes, edgeTypeMap, edgeTypes,
                        strictEdgeTypes, customExtractionInstructions, null, token));
            }
            List<CombinedExtractionOperations.ExtractedNodesAndEdges> results = Concurrency.semaphoreGather(
                    extractions, clients.getMaxCoroutines(), token);
            List<List<EntityNode>> nodes = new ArrayList<>();
            List<List<EntityEdge>> edges = new ArrayList<>();
            for (CombinedExtractionOperations.ExtractedNodesAndEdges r : results) {
                nodes.add(r.getNodes());
                edges.add(r.getEdges());
            }
            return new ExtractedBulk(nodes, edges);
        }

        // _extract_nodes_and_edges_bulk_separate: extract_nodes for every episode, then extract_edges.
        List<Supplier<NodeOperations.ExtractedNodes>> nodeExtractions = new ArrayList<>();
        for (EpisodeTuple tuple : episodeTuples) {
            nodeExtractions.add(() -> NodeOperations.extractNodes(clients, tuple.getEpisode(),
                    tuple.getPreviousEpisodes(), entityTypes, excludedEntityTypes, customExtractionInstructions,
                    token));
        }
        List<NodeOperations.ExtractedNodes> extractedResults = Concurrency.semaphoreGather(nodeExtractions,
                clients.getMaxCoroutines(), token);
        List<List<EntityNode>> extractedNodesBulk = new ArrayList<>();
        for (NodeOperations.ExtractedNodes r : extractedResults) {
            extractedNodesBulk.add(new ArrayList<>(r.getNodes()));
        }

        List<Supplier<EdgeOperations.ExtractedEdgesResult>> edgeExtractions = new ArrayList<>();
        for (int i = 0; i < episodeTuples.size(); i++) {
            EpisodeTuple tuple = episodeTuples.get(i);
            List<EntityNode> nodes = extractedNodesBulk.get(i);
            edgeExtractions.add(() -> EdgeOperations.extractEdges(clients, tuple.getEpisode(), nodes,
                    tuple.getPreviousEpisodes(), edgeTypeMap, tuple.getEpisode().getGroupId(), edgeTypes,
                    strictEdgeTypes, customExtractionInstructions, token));
        }
        List<EdgeOperations.ExtractedEdgesResult> edgeResults = Concurrency.semaphoreGather(edgeExtractions,
                clients.getMaxCoroutines(), token);

        List<List<EntityEdge>> extractedEdgesBulk = new ArrayList<>();
        for (int i = 0; i < edgeResults.size(); i++) {
            extractedEdgesBulk.add(edgeResults.get(i).getEdges());
            // As upstream: extract_edges has already appended the materialised endpoints to this list, and they are
            // appended once more here. Batch node deduplication drops the repeats.
            extractedNodesBulk.get(i).addAll(edgeResults.get(i).getMaterializedNodes());
        }
        return new ExtractedBulk(extractedNodesBulk, extractedEdgesBulk);
    }

    /** Resolves one episode's extracted entities: the shape of {@link NodeOperations#resolveExtractedNodes}. */
    @FunctionalInterface
    interface ExtractedNodesResolver {
        NodeOperations.ResolvedNodes resolve(GraphitiClients clients, List<EntityNode> extractedNodes,
                EpisodicNode episode, List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes,
                CancellationToken cancellationToken);
    }

    /**
     * Resolves the entities of a batch (upstream {@code dedupe_nodes_bulk}) in two passes: each episode's entities
     * against the graph, as {@link NodeOperations#resolveExtractedNodes} does for a single episode, then the
     * deterministic name heuristics across the union of the results, to catch duplicates that only occur within this
     * batch.
     *
     * @param clients the services
     * @param extractedNodes each episode's extracted entities, in the order of {@code episodeTuples}
     * @param episodeTuples each episode with its previous episodes
     * @param entityTypes custom entity types by name, or {@code null}
     * @param cancellationToken cancels the calls
     * @return the canonical entities of each episode (by episode id, each entity once), and every id mapped to its
     *     canonical id, for re-pointing facts
     */
    public static DedupedNodes dedupeNodesBulk(GraphitiClients clients, List<List<EntityNode>> extractedNodes,
            List<EpisodeTuple> episodeTuples, Map<String, Class<?>> entityTypes,
            CancellationToken cancellationToken) {
        return dedupeNodesBulk(clients, extractedNodes, episodeTuples, entityTypes,
                (c, nodes, episode, previous, types, token) -> NodeOperations.resolveExtractedNodes(c, nodes, episode,
                        previous, types, null, null, token),
                cancellationToken);
    }

    static DedupedNodes dedupeNodesBulk(GraphitiClients clients, List<List<EntityNode>> extractedNodes,
            List<EpisodeTuple> episodeTuples, Map<String, Class<?>> entityTypes,
            ExtractedNodesResolver resolveExtractedNodes, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(extractedNodes, "extractedNodes");
        Objects.requireNonNull(episodeTuples, "episodeTuples");
        if (extractedNodes.size() != episodeTuples.size()) {
            throw new IllegalArgumentException("There must be one list of extracted nodes per episode.");
        }
        CancellationToken token = CancellationToken.orNone(cancellationToken);

        List<Supplier<NodeOperations.ResolvedNodes>> firstPass = new ArrayList<>();
        for (int i = 0; i < extractedNodes.size(); i++) {
            List<EntityNode> nodes = extractedNodes.get(i);
            EpisodeTuple tuple = episodeTuples.get(i);
            firstPass.add(() -> resolveExtractedNodes.resolve(clients, nodes, tuple.getEpisode(),
                    tuple.getPreviousEpisodes(), entityTypes, token));
        }
        List<NodeOperations.ResolvedNodes> firstPassResults = Concurrency.semaphoreGather(firstPass,
                clients.getMaxCoroutines(), token);

        List<Map.Entry<String, List<EntityNode>>> episodeResolutions = new ArrayList<>();
        List<Map<String, String>> perEpisodeUuidMaps = new ArrayList<>();
        List<Map.Entry<String, String>> duplicatePairs = new ArrayList<>();
        for (int i = 0; i < firstPassResults.size(); i++) {
            NodeOperations.ResolvedNodes r = firstPassResults.get(i);
            episodeResolutions.add(new AbstractMap.SimpleImmutableEntry<>(episodeTuples.get(i).getEpisode().getUuid(),
                    r.getResolvedNodes()));
            perEpisodeUuidMaps.add(r.getUuidMap());
            for (NodePair d : r.getDuplicatePairs()) {
                duplicatePairs.add(pair(d.getExtracted().getUuid(), d.getResolved().getUuid()));
            }
        }

        // Second pass: the deterministic heuristics across the batch. Rebuilding the index for every node is
        // quadratic, as upstream; batches are small (CHUNK_SIZE).
        Map<String, EntityNode> canonicalNodes = new LinkedHashMap<>();
        for (Map.Entry<String, List<EntityNode>> resolution : episodeResolutions) {
            for (EntityNode node : resolution.getValue()) {
                if (canonicalNodes.isEmpty()) {
                    canonicalNodes.put(node.getUuid(), node);
                    continue;
                }
                List<EntityNode> existingCandidates = new ArrayList<>(canonicalNodes.values());
                String normalized = DedupHelpers.normalizeStringExact(node.getName());
                EntityNode exactMatch = null;
                for (EntityNode candidate : existingCandidates) {
                    if (DedupHelpers.normalizeStringExact(candidate.getName()).equals(normalized)) {
                        exactMatch = candidate;
                        break;
                    }
                }
                if (exactMatch != null) {
                    if (!exactMatch.getUuid().equals(node.getUuid())) {
                        duplicatePairs.add(pair(node.getUuid(), exactMatch.getUuid()));
                    }
                    continue;
                }

                DedupCandidateIndexes indexes = DedupHelpers.buildCandidateIndexes(existingCandidates);
                DedupResolutionState state = new DedupResolutionState(1);
                DedupHelpers.resolveWithSimilarity(Collections.singletonList(node), indexes, state);

                EntityNode resolved = state.getResolvedNodes().get(0);
                if (resolved == null) {
                    canonicalNodes.put(node.getUuid(), node);
                    continue;
                }
                canonicalNodes.putIfAbsent(resolved.getUuid(), resolved);
                if (!resolved.getUuid().equals(node.getUuid())) {
                    duplicatePairs.add(pair(node.getUuid(), resolved.getUuid()));
                }
            }
        }

        List<Map.Entry<String, String>> unionPairs = new ArrayList<>();
        for (Map<String, String> uuidMap : perEpisodeUuidMaps) {
            for (Map.Entry<String, String> entry : uuidMap.entrySet()) {
                unionPairs.add(pair(entry.getKey(), entry.getValue()));
            }
        }
        unionPairs.addAll(duplicatePairs);
        Map<String, String> compressedMap = buildDirectedUuidMap(unionPairs);

        Map<String, List<EntityNode>> nodesByEpisode = new LinkedHashMap<>();
        for (Map.Entry<String, List<EntityNode>> resolution : episodeResolutions) {
            List<EntityNode> dedupedNodes = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (EntityNode node : resolution.getValue()) {
                String canonicalUuid = compressedMap.getOrDefault(node.getUuid(), node.getUuid());
                if (!seen.add(canonicalUuid)) {
                    continue;
                }
                EntityNode canonicalNode = canonicalNodes.get(canonicalUuid);
                if (canonicalNode == null) {
                    clients.getLogger().error(
                            "Canonical node {} missing during batch dedupe; falling back to {}", canonicalUuid,
                            node.getUuid());
                    canonicalNode = node;
                }
                dedupedNodes.add(canonicalNode);
            }
            nodesByEpisode.put(resolution.getKey(), dedupedNodes);
        }
        return new DedupedNodes(nodesByEpisode, compressedMap);
    }

    /** Resolves one fact against candidates: the shape of {@link EdgeOperations#resolveExtractedEdge}. */
    @FunctionalInterface
    interface ExtractedEdgeResolver {
        EdgeOperations.ResolvedEdge resolve(GraphitiClients clients, EntityEdge extractedEdge,
                List<EntityEdge> relatedEdges, List<EntityEdge> existingEdges, EpisodicNode episode,
                Map<String, Class<?>> edgeTypeCandidates, CancellationToken cancellationToken);
    }

    /** Embeds one episode's facts. */
    @FunctionalInterface
    interface EdgeEmbedder {
        void embed(List<EntityEdge> edges, CancellationToken cancellationToken);
    }

    /**
     * Resolves the facts of a batch against each other (upstream {@code dedupe_edges_bulk}).
     *
     * <p>Every fact is embedded, then compared with every other fact of the batch (its own episode's included) between
     * the same source and target: one that shares a lowercased word with it, or whose embedding has a dot product of
     * at least 0.6 with its own after L2 normalisation, is a candidate. Each fact is resolved against its candidates
     * with {@link EdgeOperations#resolveExtractedEdge}, and duplicates are merged into the fact with the smallest id,
     * which gains their episodes.
     *
     * <p>Invalidations found here are not applied, as upstream; the facts are resolved against the graph afterwards.
     *
     * @param clients the services
     * @param extractedEdges each episode's facts, in the order of {@code episodeTuples}
     * @param episodeTuples each episode with its previous episodes
     * @param entities unused, as upstream
     * @param edgeTypes custom edge types by name, for attribute extraction
     * @param edgeTypeMap unused, as upstream
     * @param cancellationToken cancels the calls
     * @return each episode's facts (by episode id), duplicates replaced by their canonical fact
     */
    public static Map<String, List<EntityEdge>> dedupeEdgesBulk(GraphitiClients clients,
            List<List<EntityEdge>> extractedEdges, List<EpisodeTuple> episodeTuples, List<EntityNode> entities,
            Map<String, Class<?>> edgeTypes, Map<EdgeTypeSignature, List<String>> edgeTypeMap,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        return dedupeEdgesBulk(clients, extractedEdges, episodeTuples, edgeTypes,
                (edges, token) -> EdgeOperations.createEntityEdgeEmbeddings(clients.getEmbedder(), edges, token),
                EdgeOperations::resolveExtractedEdge, cancellationToken);
    }

    static Map<String, List<EntityEdge>> dedupeEdgesBulk(GraphitiClients clients,
            List<List<EntityEdge>> extractedEdges, List<EpisodeTuple> episodeTuples, Map<String, Class<?>> edgeTypes,
            EdgeEmbedder createEmbeddings, ExtractedEdgeResolver resolveExtractedEdge,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(extractedEdges, "extractedEdges");
        Objects.requireNonNull(episodeTuples, "episodeTuples");
        Objects.requireNonNull(edgeTypes, "edgeTypes");
        CancellationToken token = CancellationToken.orNone(cancellationToken);

        List<Runnable> embeddings = new ArrayList<>();
        for (List<EntityEdge> edges : extractedEdges) {
            embeddings.add(() -> createEmbeddings.embed(edges, token));
        }
        Concurrency.semaphoreGatherRun(embeddings, clients.getMaxCoroutines(), token);

        List<EntityEdge> allEdges = new ArrayList<>();
        for (List<EntityEdge> edges : extractedEdges) {
            allEdges.addAll(edges);
        }
        List<EpisodicNode> tupleEpisodes = new ArrayList<>();
        List<EntityEdge> tupleEdges = new ArrayList<>();
        List<List<EntityEdge>> tupleCandidates = new ArrayList<>();
        for (int i = 0; i < extractedEdges.size(); i++) {
            for (EntityEdge edge : extractedEdges.get(i)) {
                List<EntityEdge> candidates = new ArrayList<>();
                Set<String> edgeWords = words(edge.getFact());
                for (EntityEdge existingEdge : allEdges) {
                    if (edge.getUuid().equals(existingEdge.getUuid())) {
                        continue;
                    }
                    // Word overlap approximates BM25 and casts a wider net, which suits deduplication.
                    if (!edge.getSourceNodeUuid().equals(existingEdge.getSourceNodeUuid())
                            || !edge.getTargetNodeUuid().equals(existingEdge.getTargetNodeUuid())) {
                        continue;
                    }
                    if (!Collections.disjoint(edgeWords, words(existingEdge.getFact()))) {
                        candidates.add(existingEdge);
                        continue;
                    }
                    double similarity = SearchUtils.dot(
                            SearchUtils.normalizeL2(edge.getFactEmbedding() == null ? new float[0]
                                    : edge.getFactEmbedding()),
                            SearchUtils.normalizeL2(existingEdge.getFactEmbedding() == null ? new float[0]
                                    : existingEdge.getFactEmbedding()));
                    if (similarity >= EDGE_DEDUPE_MIN_SCORE) {
                        candidates.add(existingEdge);
                    }
                }
                tupleEpisodes.add(episodeTuples.get(i).getEpisode());
                tupleEdges.add(edge);
                tupleCandidates.add(candidates);
            }
        }

        List<Supplier<EdgeOperations.ResolvedEdge>> resolutions = new ArrayList<>();
        for (int i = 0; i < tupleEdges.size(); i++) {
            int index = i;
            resolutions.add(() -> resolveExtractedEdge.resolve(clients, tupleEdges.get(index),
                    tupleCandidates.get(index), tupleCandidates.get(index), tupleEpisodes.get(index), edgeTypes,
                    token));
        }
        List<EdgeOperations.ResolvedEdge> bulkEdgeResolutions = Concurrency.semaphoreGather(resolutions,
                clients.getMaxCoroutines(), token);

        // Invalidations are not tracked here.
        List<Map.Entry<String, String>> duplicatePairs = new ArrayList<>();
        for (int i = 0; i < bulkEdgeResolutions.size(); i++) {
            EntityEdge edge = tupleEdges.get(i);
            for (EntityEdge duplicate : bulkEdgeResolutions.get(i).getDuplicateEdges()) {
                duplicatePairs.add(pair(edge.getUuid(), duplicate.getUuid()));
            }
        }

        // 3 -> 2 and 2 -> 1 become 3 -> 1 (the smallest id).
        Map<String, String> compressedMap = compressUuidMap(duplicatePairs);

        Map<String, EntityEdge> edgeUuidMap = new HashMap<>();
        for (EntityEdge edge : allEdges) {
            edgeUuidMap.put(edge.getUuid(), edge);
        }
        for (EntityEdge edge : allEdges) {
            String canonicalUuid = compressedMap.getOrDefault(edge.getUuid(), edge.getUuid());
            if (canonicalUuid.equals(edge.getUuid())) {
                continue;
            }
            EntityEdge canonicalEdge = edgeUuidMap.get(canonicalUuid);
            for (String episodeUuid : new ArrayList<>(edge.getEpisodes())) {
                if (!canonicalEdge.getEpisodes().contains(episodeUuid)) {
                    canonicalEdge.getEpisodes().add(episodeUuid);
                }
            }
        }

        Map<String, List<EntityEdge>> edgesByEpisode = new LinkedHashMap<>();
        for (int i = 0; i < extractedEdges.size(); i++) {
            List<EntityEdge> mapped = new ArrayList<>();
            for (EntityEdge edge : extractedEdges.get(i)) {
                mapped.add(edgeUuidMap.get(compressedMap.getOrDefault(edge.getUuid(), edge.getUuid())));
            }
            edgesByEpisode.put(episodeTuples.get(i).getEpisode().getUuid(), mapped);
        }
        return edgesByEpisode;
    }

    private static Map.Entry<String, String> pair(String a, String b) {
        return new AbstractMap.SimpleImmutableEntry<>(a, b);
    }

    // set(text.lower().split()): the distinct whitespace-separated words, lowercased.
    private static Set<String> words(String text) {
        return new HashSet<>(PythonText.split(PythonText.lower(text)));
    }

    /** Union-find that roots each set at its lexicographically smallest id (upstream {@code UnionFind}). */
    static final class UnionFind {
        private final Map<String, String> parent = new HashMap<>();

        UnionFind(Iterable<String> elements) {
            for (String e : elements) {
                parent.put(e, e);
            }
        }

        String find(String x) {
            String p = parent.get(x);
            if (!p.equals(x)) {
                p = find(p);
                parent.put(x, p);
            }
            return p;
        }

        void union(String a, String b) {
            String ra = find(a);
            String rb = find(b);
            if (ra.equals(rb)) {
                return;
            }
            // Attach the lexicographically larger root under the smaller, comparing code points as Python does.
            if (PythonText.CODE_POINT_ORDER.compare(ra, rb) < 0) {
                parent.put(rb, ra);
            } else {
                parent.put(ra, rb);
            }
        }
    }
}
