// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/combined_extraction.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.BatchEdgeTimestamps;
import com.tekthar.graphiti.prompts.CombinedEntity;
import com.tekthar.graphiti.prompts.CombinedExtraction;
import com.tekthar.graphiti.prompts.CombinedFact;
import com.tekthar.graphiti.prompts.EdgeTimestamps;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.prompts.PythonText;
import com.tekthar.graphiti.utils.Concurrency;
import com.tekthar.graphiti.utils.DateTimeUtils;
import com.tekthar.graphiti.utils.TextUtils;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import org.slf4j.Logger;

/**
 * Extracts entities and the facts between them with one LLM call (upstream {@code combined_extraction}), the default
 * extraction of {@code Graphiti.addEpisodeBulk}.
 *
 * <p>Seeing both tasks at once lets the model give every entity at least one fact; entities left without a fact are
 * dropped. The facts are then dated in batches of {@link #TIMESTAMP_BATCH_SIZE} with the
 * {@code extract_edges.extract_timestamps_batch} prompt.
 */
public final class CombinedExtractionOperations {
    /** Upstream {@code TIMESTAMP_BATCH_SIZE}: facts dated per LLM call. */
    public static final int TIMESTAMP_BATCH_SIZE = 20;

    /** Upstream {@code TIMESTAMP_BATCH_ATTEMPTS}: tries per batch before its facts stay undated. */
    public static final int TIMESTAMP_BATCH_ATTEMPTS = 2;

    private CombinedExtractionOperations() {
    }

    /** Entities, facts, and each entity's 0-based episode positions. */
    public static final class ExtractedNodesAndEdges {
        private final List<EntityNode> nodes;
        private final List<EntityEdge> edges;
        private final Map<String, List<Integer>> nodeEpisodeIndexMap;

        public ExtractedNodesAndEdges(List<EntityNode> nodes, List<EntityEdge> edges,
                Map<String, List<Integer>> nodeEpisodeIndexMap) {
            this.nodes = nodes;
            this.edges = edges;
            this.nodeEpisodeIndexMap = nodeEpisodeIndexMap;
        }

        /** The entities. */
        public List<EntityNode> getNodes() {
            return nodes;
        }

        /** The facts. */
        public List<EntityEdge> getEdges() {
            return edges;
        }

        /** Entity id to the 0-based positions of its episodes. */
        public Map<String, List<Integer>> getNodeEpisodeIndexMap() {
            return nodeEpisodeIndexMap;
        }
    }

    /** Extracts from one episode. See {@link #extractNodesAndEdges(GraphitiClients, List, List, Map, List, Map, Map,
     * boolean, String, List, CancellationToken)}. */
    public static ExtractedNodesAndEdges extractNodesAndEdges(GraphitiClients clients, EpisodicNode episode,
            List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes, List<String> excludedEntityTypes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, Map<String, Class<?>> edgeTypes,
            boolean strictEdgeTypes, String customExtractionInstructions, List<EpisodicNode> timeline,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(episode, "episode");
        return extractNodesAndEdges(clients, Collections.singletonList(episode), previousEpisodes, entityTypes,
                excludedEntityTypes, edgeTypeMap, edgeTypes, strictEdgeTypes, customExtractionInstructions, timeline,
                cancellationToken);
    }

    /**
     * Extracts entities and facts from one or more episodes in a single {@code extract_nodes_and_edges.extract_message}
     * call (upstream {@code extract_nodes_and_edges}).
     *
     * <p>A fact naming an endpoint that is not among the extracted entities keeps it: the endpoint becomes a new
     * entity, unless it was extracted with an excluded type, in which case the fact is dropped.
     *
     * <p>Each entity is attributed to the episodes of the facts it takes part in; entities without facts are dropped.
     *
     * @param clients the services
     * @param episodes the episodes, at least one; the first is the primary episode (group, fallback reference time)
     * @param previousEpisodes earlier episodes, as context; nothing is extracted from them
     * @param entityTypes custom entity types by name, or {@code null}
     * @param excludedEntityTypes type names (including {@code Entity}) not to extract, or {@code null}
     * @param edgeTypeMap which custom edge types may join which entity labels, or {@code null}
     * @param edgeTypes custom edge types by name, or {@code null}
     * @param strictEdgeTypes keep only facts of a custom edge type
     * @param customExtractionInstructions extra instructions for the prompt, or {@code null}
     * @param timeline the episodes in order with context-only turns between them, or {@code null} to render the
     *     episodes alone
     * @param cancellationToken cancels the calls
     * @return the entities, the facts, and each entity's 0-based episode positions
     */
    public static ExtractedNodesAndEdges extractNodesAndEdges(GraphitiClients clients, List<EpisodicNode> episodes,
            List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes, List<String> excludedEntityTypes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, Map<String, Class<?>> edgeTypes,
            boolean strictEdgeTypes, String customExtractionInstructions, List<EpisodicNode> timeline,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(episodes, "episodes");
        Objects.requireNonNull(previousEpisodes, "previousEpisodes");
        if (episodes.isEmpty()) {
            throw new IllegalArgumentException("At least one episode is required.");
        }
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        EpisodicNode primaryEpisode = episodes.get(0);
        Logger logger = clients.getLogger();
        long start = System.nanoTime();

        List<Map<String, Object>> entityTypesContext = NodeOperations.filterEntityTypesContext(
                NodeOperations.buildEntityTypesContext(entityTypes), excludedEntityTypes);
        if (entityTypesContext.isEmpty()) {
            logger.debug("No entity types available for combined extraction after exclusions");
            return new ExtractedNodesAndEdges(new ArrayList<>(), new ArrayList<>(), new LinkedHashMap<>());
        }

        // Edge types context, in the same shape as the separate extraction path.
        List<Map<String, Object>> edgeTypesContext = new ArrayList<>();
        if (edgeTypes != null && !edgeTypes.isEmpty() && edgeTypeMap != null && !edgeTypeMap.isEmpty()) {
            edgeTypesContext = EdgeOperations.edgeTypesContext(edgeTypes, edgeTypeMap);
        }

        if (strictEdgeTypes && edgeTypesContext.isEmpty()) {
            logger.debug("No edge types available for strict combined extraction");
            return new ExtractedNodesAndEdges(new ArrayList<>(), new ArrayList<>(), new LinkedHashMap<>());
        }

        Set<String> allowedEdgeTypeNames = strictEdgeTypes
                ? new HashSet<>(edgeTypes == null ? Collections.emptySet() : edgeTypes.keySet()) : null;

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("episode_content", timeline != null && !timeline.isEmpty()
                ? TextUtils.concatenateTimeline(episodes, timeline) : TextUtils.concatenateEpisodes(episodes));
        context.put("previous_episodes", NodeOperations.previousEpisodesContext(previousEpisodes));
        context.put("custom_extraction_instructions",
                customExtractionInstructions == null ? "" : customExtractionInstructions);
        context.put("entity_types", entityTypesContext);
        context.put("edge_types", edgeTypesContext);
        context.put("strict_edge_types", strictEdgeTypes);

        CombinedExtraction response = clients.completePromptAs(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE,
                context, CombinedExtraction.class, null, primaryEpisode.getGroupId(), null, false, token);
        List<CombinedEntity> responseEntities = response.getEntities() == null ? Collections.emptyList()
                : response.getEntities();
        List<CombinedFact> responseEdges = response.getEdges() == null ? Collections.emptyList()
                : response.getEdges();

        if (logger.isDebugEnabled()) {
            logger.debug("Combined extraction: {} entities, {} edges in {} ms", responseEntities.size(),
                    responseEdges.size(), MaintenanceLog.ms((System.nanoTime() - start) / 1e6));
        }

        // --- Nodes ---
        List<EntityNode> extractedNodes = new ArrayList<>();
        Set<String> excludedEntityNames = new HashSet<>();
        for (CombinedEntity entity : responseEntities) {
            if (PythonText.strip(entity.getName()).isEmpty()) {
                continue;
            }
            int typeId = entity.getEntityTypeId();
            String typeName = typeId >= 0 && typeId < entityTypesContext.size()
                    ? PythonText.str(entityTypesContext.get(typeId).get("entity_type_name"))
                    : DedupHelpers.ENTITY_BASE_LABEL;
            if (excludedEntityTypes != null && !excludedEntityTypes.isEmpty()
                    && excludedEntityTypes.contains(typeName)) {
                excludedEntityNames.add(DedupHelpers.normalizeStringExact(entity.getName()));
                logger.debug("Excluding entity of type \"{}\"", typeName);
                continue;
            }
            // Upstream builds the labels from a set; here Entity always comes first.
            EntityNode node = new EntityNode(entity.getName(), primaryEpisode.getGroupId());
            node.setLabels(NodeOperations.labelsFor(typeName));
            node.setSummary("");
            node.setCreatedAt(DateTimeUtils.utcNow());
            extractedNodes.add(node);
        }

        // Collapse exact same-name nodes; episode attribution comes from the facts below.
        Map<String, List<Integer>> nodeEpisodeIndexMap = new LinkedHashMap<>();
        extractedNodes = new ArrayList<>(
                NodeOperations.collapseExactDuplicateExtractedNodes(extractedNodes, nodeEpisodeIndexMap));

        // --- Edges ---
        Map<String, EntityNode> nameToNode = new HashMap<>();
        for (EntityNode node : extractedNodes) {
            nameToNode.put(DedupHelpers.normalizeStringExact(node.getName()), node);
        }

        List<EntityEdge> extractedEdges = new ArrayList<>();
        Set<String> materializedEndpointUuids = new HashSet<>();
        for (CombinedFact edgeData : responseEdges) {
            if (PythonText.strip(edgeData.getFact()).isEmpty()) {
                logger.debug("Skipping edge with empty fact");
                continue;
            }
            List<Integer> episodeIndices = edgeData.getEpisodeIndices() == null ? Collections.emptyList()
                    : edgeData.getEpisodeIndices();
            List<String> edgeEpisodeUuids = episodeUuidsForFact(episodeIndices, episodes);
            OffsetDateTime edgeReferenceTime = EdgeOperations.referenceTimeFor(episodeIndices, episodes,
                    primaryEpisode);

            String sourceName = PythonText.strip(edgeData.getSourceEntityName());
            String targetName = PythonText.strip(edgeData.getTargetEntityName());
            if (sourceName.isEmpty() || targetName.isEmpty()) {
                logger.debug("Skipping edge with empty source or target entity name");
                continue;
            }
            if (allowedEdgeTypeNames != null && !allowedEdgeTypeNames.contains(edgeData.getRelationType())) {
                logger.debug("Skipping edge with relation type \"{}\" not in strict edge ontology",
                        edgeData.getRelationType());
                continue;
            }
            String sourceKey = DedupHelpers.normalizeStringExact(sourceName);
            String targetKey = DedupHelpers.normalizeStringExact(targetName);
            if (excludedEntityNames.contains(sourceKey) || excludedEntityNames.contains(targetKey)) {
                logger.debug("Skipping edge with excluded entity endpoint");
                continue;
            }

            EntityNode sourceNode = resolveEndpoint(sourceName, sourceKey, nameToNode, extractedNodes,
                    primaryEpisode.getGroupId(), materializedEndpointUuids);
            EntityNode targetNode = resolveEndpoint(targetName, targetKey, nameToNode, extractedNodes,
                    primaryEpisode.getGroupId(), materializedEndpointUuids);

            EntityEdge edge = new EntityEdge(primaryEpisode.getGroupId(), sourceNode.getUuid(), targetNode.getUuid(),
                    DateTimeUtils.utcNow(), edgeData.getRelationType(), edgeData.getFact());
            edge.setEpisodes(edgeEpisodeUuids);
            edge.setReferenceTime(edgeReferenceTime);
            extractedEdges.add(edge);
        }

        if (!extractedEdges.isEmpty()) {
            dateFacts(clients, extractedEdges, token);
        }

        // --- Node attribution from facts; nodes without facts are dropped ---
        Map<String, Integer> episodeUuidToIdx = new HashMap<>();
        for (int i = 0; i < episodes.size(); i++) {
            episodeUuidToIdx.put(episodes.get(i).getUuid(), i);
        }
        Set<String> connectedNodeUuids = new HashSet<>();
        for (EntityEdge edge : extractedEdges) {
            connectedNodeUuids.add(edge.getSourceNodeUuid());
            connectedNodeUuids.add(edge.getTargetNodeUuid());
        }
        int orphanCount = 0;
        List<EntityNode> connected = new ArrayList<>();
        for (EntityNode n : extractedNodes) {
            if (connectedNodeUuids.contains(n.getUuid())) {
                connected.add(n);
            } else {
                orphanCount++;
            }
        }
        if (orphanCount > 0) {
            logger.debug("Dropping {} orphan node(s) with no connecting edges", orphanCount);
        }
        extractedNodes = connected;
        int survivingMaterialized = 0;
        for (String uuid : materializedEndpointUuids) {
            if (connectedNodeUuids.contains(uuid)) {
                survivingMaterialized++;
            }
        }
        if (survivingMaterialized > 0) {
            logger.warn("Materialized {} dangling edge endpoint node(s) for group_id={}", survivingMaterialized,
                    primaryEpisode.getGroupId());
        }

        for (EntityEdge edge : extractedEdges) {
            for (String nodeUuid : new String[] {edge.getSourceNodeUuid(), edge.getTargetNodeUuid()}) {
                List<Integer> positions = new ArrayList<>();
                for (String u : edge.getEpisodes()) {
                    Integer idx = episodeUuidToIdx.get(u);
                    if (idx != null) {
                        positions.add(idx);
                    }
                }
                List<Integer> existing = nodeEpisodeIndexMap.getOrDefault(nodeUuid, Collections.emptyList());
                nodeEpisodeIndexMap.put(nodeUuid, NodeOperations.sortedUnion(existing, positions));
            }
        }

        logger.debug("Combined extraction final: {} nodes, {} edges (from {} raw)", extractedNodes.size(),
                extractedEdges.size(), responseEdges.size());

        return new ExtractedNodesAndEdges(extractedNodes, extractedEdges, nodeEpisodeIndexMap);
    }

    private static EntityNode resolveEndpoint(String name, String key, Map<String, EntityNode> nameToNode,
            List<EntityNode> extractedNodes, String groupId, Set<String> materializedEndpointUuids) {
        EntityNode node = nameToNode.get(key);
        if (node != null) {
            return node;
        }
        int before = extractedNodes.size();
        node = DanglingEndpoints.materializeDanglingEndpointNode(name, groupId, nameToNode, extractedNodes);
        if (extractedNodes.size() > before) {
            materializedEndpointUuids.add(node.getUuid());
        }
        return node;
    }

    // _episode_uuids_for_fact: the fact's episodes by index; every episode when none is in range.
    private static List<String> episodeUuidsForFact(List<Integer> episodeIndices, List<EpisodicNode> episodes) {
        List<String> uuids = new ArrayList<>();
        for (Integer idx : episodeIndices) {
            if (idx != null && idx >= 0 && idx < episodes.size()) {
                uuids.add(episodes.get(idx).getUuid());
            }
        }
        if (uuids.isEmpty()) {
            for (EpisodicNode ep : episodes) {
                uuids.add(ep.getUuid());
            }
        }
        return uuids;
    }

    // Dates the facts in groups of TIMESTAMP_BATCH_SIZE, concurrently. A group whose calls all fail stays undated.
    private static void dateFacts(GraphitiClients clients, List<EntityEdge> edges,
            CancellationToken cancellationToken) {
        List<List<EntityEdge>> groups = new ArrayList<>();
        for (int start = 0; start < edges.size(); start += TIMESTAMP_BATCH_SIZE) {
            groups.add(edges.subList(start, Math.min(edges.size(), start + TIMESTAMP_BATCH_SIZE)));
        }
        List<Supplier<BatchEdgeTimestamps>> operations = new ArrayList<>();
        for (List<EntityEdge> group : groups) {
            operations.add(() -> extractGroupTimestamps(clients, group, cancellationToken));
        }
        List<BatchEdgeTimestamps> results = Concurrency.semaphoreGather(operations, clients.getMaxCoroutines(),
                cancellationToken);

        for (int g = 0; g < groups.size(); g++) {
            List<EntityEdge> group = groups.get(g);
            BatchEdgeTimestamps batchResult = results.get(g);
            if (batchResult == null) {
                continue;
            }
            List<EdgeTimestamps> timestamps = batchResult.getTimestamps() == null ? Collections.emptyList()
                    : batchResult.getTimestamps();
            if (timestamps.size() != group.size()) {
                clients.getLogger().warn("Batch timestamp count mismatch: got {} timestamps for {} facts",
                        timestamps.size(), group.size());
            }
            for (int i = 0; i < Math.min(group.size(), timestamps.size()); i++) {
                EdgeTimestamps ts = timestamps.get(i);
                if (ts != null) {
                    TemporalEdgeUtils.applyExtractedTimestamps(group.get(i), ts.getValidAt(), ts.getInvalidAt(),
                            group.get(i).getReferenceTime());
                }
            }
        }
    }

    private static BatchEdgeTimestamps extractGroupTimestamps(GraphitiClients clients, List<EntityEdge> group,
            CancellationToken cancellationToken) {
        List<Map<String, Object>> factsWithReference = new ArrayList<>();
        for (EntityEdge edge : group) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("fact", edge.getFact());
            entry.put("reference_time",
                    edge.getReferenceTime() != null ? PythonText.isoFormat(edge.getReferenceTime()) : "unknown");
            factsWithReference.add(entry);
        }
        for (int attempt = 1; attempt <= TIMESTAMP_BATCH_ATTEMPTS; attempt++) {
            try {
                // The prompt is built again for each attempt, as upstream.
                Map<String, Object> context = new LinkedHashMap<>();
                context.put("facts", factsWithReference);
                return clients.completePromptAs(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS_BATCH, context,
                        BatchEdgeTimestamps.class, ModelSize.SMALL, null, null, false, cancellationToken);
            } catch (CancellationException | ModelCallRefusedException e) {
                throw e;
            } catch (RuntimeException e) {
                clients.getLogger().warn("Failed to extract batch timestamps for {} facts (attempt {} of {})",
                        group.size(), attempt, TIMESTAMP_BATCH_ATTEMPTS, e);
            }
        }
        return null;
    }
}
