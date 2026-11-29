// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/edge_operations.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.EdgeDuplicate;
import com.tekthar.graphiti.prompts.EdgeTimestamps;
import com.tekthar.graphiti.prompts.ExtractedEdge;
import com.tekthar.graphiti.prompts.ExtractedEdges;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.prompts.PythonText;
import com.tekthar.graphiti.search.SearchConfigRecipes;
import com.tekthar.graphiti.search.SearchEngine;
import com.tekthar.graphiti.search.SearchFilters;
import com.tekthar.graphiti.search.SearchResults;
import com.tekthar.graphiti.utils.Concurrency;
import com.tekthar.graphiti.utils.DateTimeUtils;
import com.tekthar.graphiti.utils.TextUtils;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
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
 * The fact (entity edge) side of ingestion: extracting facts between entities, resolving them against the graph
 * (duplicates and contradictions), dating them, and invalidating the facts they supersede.
 *
 * <p><b>Custom edge types.</b> Upstream's {@code dict[str, type[BaseModel]]} is a {@code Map<String, Class<?>>} of
 * type name to a class written like a response model (see {@link EntityTypesUtils}). The class's
 * {@code @JsonClassDescription} plays the role of the Pydantic docstring (the {@code fact_type_description} the LLM
 * sees), and its fields are the attributes the LLM fills in, named in snake_case (or by {@code @JsonProperty}).
 * Extracted attributes land in {@link EntityEdge#getAttributes()} as JSON-shaped values (String, Long, Double,
 * Boolean, null, lists and maps).
 *
 * <p><b>Edge type map.</b> Upstream's {@code dict[tuple[str, str], list[str]]} is a
 * {@code Map<EdgeTypeSignature, List<String>>} keyed by (source, target) entity labels, listing the edge type names
 * allowed between them. Iteration order is significant (it orders the signatures shown to the LLM), so pass an
 * insertion-ordered map.
 *
 * <p><b>LLM calls.</b> Every call goes through {@link GraphitiClients#completePrompt}, so prompt overrides and prompt
 * routing apply. Upstream's per-edge helpers take an {@code llm_client} plus optional {@code clients}; here they take
 * {@link GraphitiClients} first, which covers both.
 *
 * <p><b>Logging.</b> Messages go to the logger of {@link GraphitiClients#getLlmClient()}.
 */
public final class EdgeOperations {
    /** Upstream {@code DEFAULT_EDGE_NAME}: the name a fact gets when its custom type does not fit. */
    public static final String DEFAULT_EDGE_NAME = "RELATES_TO";

    /** The output token cap of the fact extraction call (upstream {@code extract_edges_max_tokens}). */
    public static final int EXTRACT_EDGES_MAX_TOKENS = 16384;

    /** The name of the edge marking one entity as a duplicate of another. */
    public static final String IS_DUPLICATE_OF_EDGE_NAME = "IS_DUPLICATE_OF";

    private EdgeOperations() {
    }

    /** Facts extracted from episodes, and the endpoint entities materialised for them. */
    public static final class ExtractedEdgesResult {
        private final List<EntityEdge> edges;
        private final List<EntityNode> materializedNodes;

        public ExtractedEdgesResult(List<EntityEdge> edges, List<EntityNode> materializedNodes) {
            this.edges = edges;
            this.materializedNodes = materializedNodes;
        }

        /** The facts. */
        public List<EntityEdge> getEdges() {
            return edges;
        }

        /** The endpoint entities materialised onto the caller's node list. */
        public List<EntityNode> getMaterializedNodes() {
            return materializedNodes;
        }
    }

    /** The outcome of {@link #resolveExtractedEdges}. */
    public static final class ResolvedEdges {
        private final List<EntityEdge> resolvedEdges;
        private final List<EntityEdge> invalidatedEdges;
        private final List<EntityEdge> newEdges;

        public ResolvedEdges(List<EntityEdge> resolvedEdges, List<EntityEdge> invalidatedEdges,
                List<EntityEdge> newEdges) {
            this.resolvedEdges = resolvedEdges;
            this.invalidatedEdges = invalidatedEdges;
            this.newEdges = newEdges;
        }

        /** All resolved facts (existing facts where a duplicate was found). */
        public List<EntityEdge> getResolvedEdges() {
            return resolvedEdges;
        }

        /** The existing facts invalidated. */
        public List<EntityEdge> getInvalidatedEdges() {
            return invalidatedEdges;
        }

        /** The resolved facts that are new to the graph. */
        public List<EntityEdge> getNewEdges() {
            return newEdges;
        }
    }

    /** The outcome of {@link #resolveExtractedEdge}. */
    public static final class ResolvedEdge {
        private final EntityEdge resolvedEdge;
        private final List<EntityEdge> invalidatedEdges;
        private final List<EntityEdge> duplicateEdges;

        public ResolvedEdge(EntityEdge resolvedEdge, List<EntityEdge> invalidatedEdges,
                List<EntityEdge> duplicateEdges) {
            this.resolvedEdge = resolvedEdge;
            this.invalidatedEdges = invalidatedEdges;
            this.duplicateEdges = duplicateEdges;
        }

        /** The resolved fact (an existing one when a duplicate was found). */
        public EntityEdge getResolvedEdge() {
            return resolvedEdge;
        }

        /** The facts it invalidated. */
        public List<EntityEdge> getInvalidatedEdges() {
            return invalidatedEdges;
        }

        /** The duplicates found. */
        public List<EntityEdge> getDuplicateEdges() {
            return duplicateEdges;
        }
    }

    /** Custom edge types kept for each fact, as {@link #enforceEdgeTypeSignatures} returns them. */
    public static final class SignedEdges {
        private final List<EntityEdge> edges;
        private final List<Map<String, Class<?>>> edgeTypes;

        public SignedEdges(List<EntityEdge> edges, List<Map<String, Class<?>>> edgeTypes) {
            this.edges = edges;
            this.edgeTypes = edgeTypes;
        }

        /** The kept facts, in input order. */
        public List<EntityEdge> getEdges() {
            return edges;
        }

        /** Each kept fact's matching edge types. */
        public List<Map<String, Class<?>>> getEdgeTypes() {
            return edgeTypes;
        }
    }

    /** Builds episodic (MENTIONED_IN) edges from one episode to each entity (upstream {@code build_episodic_edges}). */
    public static List<EpisodicEdge> buildEpisodicEdges(List<EntityNode> entityNodes, String episodeUuid,
            OffsetDateTime createdAt) {
        return buildEpisodicEdges(entityNodes, Collections.singletonList(episodeUuid), createdAt, null);
    }

    /**
     * Builds episodic (MENTIONED_IN) edges between episodes and entities (upstream {@code build_episodic_edges}).
     *
     * @param entityNodes the entities to link
     * @param episodeUuids the episodes' ids
     * @param createdAt the edges' creation time
     * @param nodeEpisodeIndexMap optional entity id to 0-based positions in {@code episodeUuids}. An entity listed here
     *     is linked only to those episodes (out-of-range positions are skipped); every other entity is linked to
     *     every episode.
     * @return the edges, entity by entity
     */
    public static List<EpisodicEdge> buildEpisodicEdges(List<EntityNode> entityNodes, List<String> episodeUuids,
            OffsetDateTime createdAt, Map<String, List<Integer>> nodeEpisodeIndexMap) {
        Objects.requireNonNull(entityNodes, "entityNodes");
        Objects.requireNonNull(episodeUuids, "episodeUuids");
        List<EpisodicEdge> episodicEdges = new ArrayList<>();
        for (EntityNode node : entityNodes) {
            List<Integer> indices;
            List<Integer> mapped = nodeEpisodeIndexMap == null || nodeEpisodeIndexMap.isEmpty() ? null
                    : nodeEpisodeIndexMap.get(node.getUuid());
            if (mapped != null) {
                indices = mapped;
            } else {
                indices = new ArrayList<>();
                for (int i = 0; i < episodeUuids.size(); i++) {
                    indices.add(i);
                }
            }
            for (int idx : indices) {
                if (idx >= 0 && idx < episodeUuids.size()) {
                    episodicEdges.add(new EpisodicEdge(node.getGroupId(), episodeUuids.get(idx), node.getUuid(),
                            createdAt));
                }
            }
        }
        return episodicEdges;
    }

    /** Builds membership edges from a community to each entity (upstream {@code build_community_edges}). */
    public static List<CommunityEdge> buildCommunityEdges(List<EntityNode> entityNodes, CommunityNode communityNode,
            OffsetDateTime createdAt) {
        Objects.requireNonNull(entityNodes, "entityNodes");
        Objects.requireNonNull(communityNode, "communityNode");
        List<CommunityEdge> edges = new ArrayList<>();
        for (EntityNode node : entityNodes) {
            edges.add(new CommunityEdge(communityNode.getGroupId(), communityNode.getUuid(), node.getUuid(),
                    createdAt));
        }
        return edges;
    }

    /** Extracts facts from one episode. See {@link #extractEdges(GraphitiClients, List, List, List, Map, String, Map,
     * boolean, String, CancellationToken)}. */
    public static ExtractedEdgesResult extractEdges(GraphitiClients clients, EpisodicNode episode,
            List<EntityNode> nodes, List<EpisodicNode> previousEpisodes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, String groupId, Map<String, Class<?>> edgeTypes,
            boolean strictEdgeTypes, String customExtractionInstructions, CancellationToken cancellationToken) {
        return extractEdges(clients, Collections.singletonList(episode), nodes, previousEpisodes, edgeTypeMap, groupId,
                edgeTypes, strictEdgeTypes, customExtractionInstructions, cancellationToken);
    }

    /**
     * Extracts facts between {@code nodes} from one or more episodes with the {@code extract_edges.edge} prompt
     * (upstream {@code extract_edges}).
     *
     * <p>Several episodes are concatenated with {@code [Episode N]} headers and the LLM attributes each fact to them;
     * each fact is linked to its episodes (all of them when it names none in range).
     *
     * <p>A fact naming an endpoint that is not in {@code nodes} keeps that endpoint: a new entity is materialised and
     * appended to {@code nodes}. Materialised entities whose facts are all filtered out are removed from {@code nodes}
     * again.
     *
     * <p>With {@code strictEdgeTypes}, only facts named after one of {@code edgeTypes} are kept, and nothing is
     * extracted when there are no edge types.
     *
     * @param clients the services
     * @param episodes the episodes, at least one; the first is the primary episode
     * @param nodes the resolved entities of these episodes (a mutable list); materialised endpoints are added to it
     * @param previousEpisodes earlier episodes, as context
     * @param edgeTypeMap which custom edge types may join which entity labels
     * @param groupId the group of the new facts; {@code null} or empty uses the primary episode's group
     * @param edgeTypes custom edge types by name, or {@code null}
     * @param strictEdgeTypes keep only facts of a custom edge type
     * @param customExtractionInstructions extra instructions for the prompt, or {@code null}
     * @param cancellationToken cancels the call
     * @return the facts, and the endpoint entities materialised onto {@code nodes}
     */
    public static ExtractedEdgesResult extractEdges(GraphitiClients clients, List<EpisodicNode> episodes,
            List<EntityNode> nodes, List<EpisodicNode> previousEpisodes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, String groupId, Map<String, Class<?>> edgeTypes,
            boolean strictEdgeTypes, String customExtractionInstructions, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(episodes, "episodes");
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(previousEpisodes, "previousEpisodes");
        Objects.requireNonNull(edgeTypeMap, "edgeTypeMap");
        if (episodes.isEmpty()) {
            throw new IllegalArgumentException("At least one episode is required.");
        }

        Logger logger = clients.getLlmClient().getLogger();
        EpisodicNode primaryEpisode = episodes.get(0);
        Set<String> initialNodeUuids = new HashSet<>();
        for (EntityNode n : nodes) {
            initialNodeUuids.add(n.getUuid());
        }

        List<Map<String, Object>> edgeTypesContext = edgeTypesContext(edgeTypes, edgeTypeMap);

        if (strictEdgeTypes && edgeTypesContext.isEmpty()) {
            return new ExtractedEdgesResult(new ArrayList<>(), new ArrayList<>());
        }

        Set<String> allowedEdgeTypeNames = strictEdgeTypes
                ? new HashSet<>(edgeTypes == null ? Collections.emptySet() : edgeTypes.keySet()) : null;

        // Normalised name to node, for validation and materialisation. Later nodes win, as a dict comprehension.
        Map<String, EntityNode> nameToNode = new HashMap<>();
        for (EntityNode node : nodes) {
            nameToNode.put(DedupHelpers.normalizeStringExact(node.getName()), node);
        }

        String episodeAttribution = "";
        if (episodes.size() > 1) {
            episodeAttribution = "\n8. **Episode Attribution**: The CURRENT_MESSAGE contains multiple episodes labeled "
                    + "[Episode 0], [Episode 1], etc. Each episode header includes a timestamp indicating "
                    + "when that episode occurred. Use the per-episode timestamp to resolve relative time "
                    + "mentions within each episode rather than relying solely on REFERENCE_TIME. "
                    + "For each extracted fact, set `episode_indices` "
                    + "to the 0-based list of episode numbers that the fact was derived from. "
                    + "A fact sourced from Episodes 0 and 1 should have `episode_indices: [0, 1]`.";
        }

        // The latest episode's timestamp is the primary reference time (the first one on ties, as Python's max).
        EpisodicNode latestEpisode = episodes.get(0);
        for (EpisodicNode ep : episodes) {
            if (ep.getValidAt().isAfter(latestEpisode.getValidAt())) {
                latestEpisode = ep;
            }
        }

        List<Map<String, Object>> nodesContext = new ArrayList<>();
        for (EntityNode node : nodes) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", node.getName());
            entry.put("entity_types", new ArrayList<>(node.getLabels()));
            nodesContext.add(entry);
        }

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("episode_content", TextUtils.concatenateEpisodes(episodes));
        context.put("nodes", nodesContext);
        context.put("previous_episodes", NodeOperations.previousEpisodesContext(previousEpisodes));
        context.put("reference_time", latestEpisode.getValidAt());
        context.put("edge_types", edgeTypesContext);
        context.put("strict_edge_types", strictEdgeTypes);
        context.put("custom_extraction_instructions",
                (customExtractionInstructions == null ? "" : customExtractionInstructions) + episodeAttribution);

        String edgeGroupId = groupId == null || groupId.isEmpty() ? primaryEpisode.getGroupId() : groupId;
        ExtractedEdges llmResponse = clients.completePromptAs(PromptNames.EXTRACT_EDGES_EDGE, context,
                ExtractedEdges.class, null, edgeGroupId, EXTRACT_EDGES_MAX_TOKENS, false, cancellationToken);
        List<ExtractedEdge> responseEdges = llmResponse.getEdges() == null ? Collections.emptyList()
                : llmResponse.getEdges();

        // Validate entity names; materialise dangling endpoints only for facts that are kept.
        List<Object[]> edgesData = new ArrayList<>();
        for (ExtractedEdge edgeData : responseEdges) {
            String sourceName = PythonText.strip(edgeData.getSourceEntityName());
            String targetName = PythonText.strip(edgeData.getTargetEntityName());
            if (sourceName.isEmpty() || targetName.isEmpty()) {
                logger.warn("Skipping edge with empty source or target entity name");
                continue;
            }
            if (PythonText.strip(edgeData.getFact()).isEmpty()) {
                continue;
            }
            if (allowedEdgeTypeNames != null && !allowedEdgeTypeNames.contains(edgeData.getRelationType())) {
                logger.debug("Skipping edge with relation type \"{}\" not in strict edge ontology",
                        edgeData.getRelationType());
                continue;
            }
            EntityNode sourceNode = nameToNode.get(DedupHelpers.normalizeStringExact(sourceName));
            if (sourceNode == null) {
                sourceNode = DanglingEndpoints.materializeDanglingEndpointNode(sourceName, edgeGroupId, nameToNode,
                        nodes);
            }
            EntityNode targetNode = nameToNode.get(DedupHelpers.normalizeStringExact(targetName));
            if (targetNode == null) {
                targetNode = DanglingEndpoints.materializeDanglingEndpointNode(targetName, edgeGroupId, nameToNode,
                        nodes);
            }
            // Keep the canonical names for the conversion loop below.
            edgesData.add(new Object[] {edgeData, sourceNode.getName(), targetNode.getName()});
        }

        if (edgesData.isEmpty()) {
            List<EntityNode> pruned = DanglingEndpoints.pruneUnreferencedMaterializedNodes(nodes, initialNodeUuids,
                    new HashSet<>());
            return new ExtractedEdgesResult(new ArrayList<>(), pruned);
        }

        List<EntityEdge> edges = new ArrayList<>();
        for (Object[] item : edgesData) {
            ExtractedEdge edgeData = (ExtractedEdge) item[0];
            EntityNode sourceNode = nameToNode.get(DedupHelpers.normalizeStringExact((String) item[1]));
            EntityNode targetNode = nameToNode.get(DedupHelpers.normalizeStringExact((String) item[2]));
            if (sourceNode == null || targetNode == null) {
                logger.warn("Could not find source or target node for extracted edge");
                continue;
            }

            OffsetDateTime validAt = null;
            OffsetDateTime invalidAt = null;
            if (edgeData.getValidAt() != null && !edgeData.getValidAt().isEmpty()) {
                validAt = TemporalEdgeUtils.tryParseIsoDateTime(edgeData.getValidAt());
                if (validAt == null) {
                    logger.warn("Error parsing valid_at date, skipping");
                }
            }
            if (edgeData.getInvalidAt() != null && !edgeData.getInvalidAt().isEmpty()) {
                invalidAt = TemporalEdgeUtils.tryParseIsoDateTime(edgeData.getInvalidAt());
                if (invalidAt == null) {
                    logger.warn("Error parsing invalid_at date. Input: {}", edgeData.getInvalidAt());
                }
            }

            // Map episode_indices (0-based) to episode ids; fall back to every episode when none is in range.
            List<Integer> episodeIndices = edgeData.getEpisodeIndices() == null ? Collections.emptyList()
                    : edgeData.getEpisodeIndices();
            List<String> edgeEpisodeUuids = new ArrayList<>();
            for (Integer idx : episodeIndices) {
                if (idx != null && idx >= 0 && idx < episodes.size()) {
                    edgeEpisodeUuids.add(episodes.get(idx).getUuid());
                }
            }
            if (edgeEpisodeUuids.isEmpty()) {
                for (EpisodicNode ep : episodes) {
                    edgeEpisodeUuids.add(ep.getUuid());
                }
            }

            OffsetDateTime edgeReferenceTime = referenceTimeFor(episodeIndices, episodes, primaryEpisode);
            TemporalEdgeUtils.TemporalBounds bounds = TemporalEdgeUtils.normalizeFutureTemporalBounds(
                    edgeData.getFact(), edgeReferenceTime, validAt, invalidAt);

            EntityEdge edge = new EntityEdge(edgeGroupId, sourceNode.getUuid(), targetNode.getUuid(),
                    DateTimeUtils.utcNow(), edgeData.getRelationType(), edgeData.getFact());
            edge.setEpisodes(edgeEpisodeUuids);
            edge.setValidAt(bounds.getValidAt());
            edge.setInvalidAt(bounds.getInvalidAt());
            edge.setReferenceTime(edgeReferenceTime);
            edges.add(edge);
        }

        Set<String> referencedUuids = new HashSet<>();
        for (EntityEdge e : edges) {
            referencedUuids.add(e.getSourceNodeUuid());
            referencedUuids.add(e.getTargetNodeUuid());
        }
        List<EntityNode> materializedNodes = DanglingEndpoints.pruneUnreferencedMaterializedNodes(nodes,
                initialNodeUuids, referencedUuids);
        if (!materializedNodes.isEmpty()) {
            logger.warn("Materialized {} dangling edge endpoint node(s) for group_id={}", materializedNodes.size(),
                    edgeGroupId);
        }
        return new ExtractedEdgesResult(edges, materializedNodes);
    }

    /** The episode of the first episode index if it is in range, else the primary episode: its {@code validAt}. */
    static OffsetDateTime referenceTimeFor(List<Integer> episodeIndices, List<EpisodicNode> episodes,
            EpisodicNode primaryEpisode) {
        if (!episodeIndices.isEmpty()) {
            Integer first = episodeIndices.get(0);
            if (first != null && first >= 0 && first < episodes.size()) {
                return episodes.get(first).getValidAt();
            }
        }
        return primaryEpisode.getValidAt();
    }

    /** The FACT TYPES context of the extraction prompts: each edge type with its signatures and description. */
    static List<Map<String, Object>> edgeTypesContext(Map<String, Class<?>> edgeTypes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap) {
        // Edge type name to every signature that allows it, in map order.
        Map<String, List<List<String>>> edgeTypeSignaturesMap = new HashMap<>();
        if (edgeTypeMap != null) {
            for (Map.Entry<EdgeTypeSignature, List<String>> entry : edgeTypeMap.entrySet()) {
                for (String edgeType : entry.getValue()) {
                    edgeTypeSignaturesMap.computeIfAbsent(edgeType, k -> new ArrayList<>())
                            .add(Arrays.asList(entry.getKey().getSource(), entry.getKey().getTarget()));
                }
            }
        }
        List<Map<String, Object>> context = new ArrayList<>();
        if (edgeTypes != null) {
            for (Map.Entry<String, Class<?>> entry : edgeTypes.entrySet()) {
                Map<String, Object> type = new LinkedHashMap<>();
                type.put("fact_type_name", entry.getKey());
                List<List<String>> signatures = edgeTypeSignaturesMap.get(entry.getKey());
                type.put("fact_type_signatures", signatures != null ? signatures
                        : Collections.singletonList(
                                Arrays.asList(DedupHelpers.ENTITY_BASE_LABEL, DedupHelpers.ENTITY_BASE_LABEL)));
                type.put("fact_type_description", EntityTypesUtils.getDescription(entry.getValue()));
                context.add(type);
            }
        }
        return context;
    }

    /**
     * {@link #resolveExtractedEdges(GraphitiClients, List, EpisodicNode, List, Map, Map, List, boolean, Map,
     * CancellationToken)} without overrides, strictness or invalidation tracking.
     */
    public static ResolvedEdges resolveExtractedEdges(GraphitiClients clients, List<EntityEdge> extractedEdges,
            EpisodicNode episode, List<EntityNode> entities, Map<String, Class<?>> edgeTypes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap) {
        return resolveExtractedEdges(clients, extractedEdges, episode, entities, edgeTypes, edgeTypeMap, null, false,
                null, CancellationToken.NONE);
    }

    /**
     * Resolves extracted facts against the graph (upstream {@code resolve_extracted_edges}): drops or renames facts
     * that break their custom type's signature, removes in-batch duplicates, finds duplicate candidates (same
     * endpoints, either direction) and invalidation candidates (anywhere in the group) by hybrid search, asks the LLM
     * which are duplicates or contradictions, dates new facts, and invalidates the facts they supersede.
     *
     * <p>A fact named after a custom edge type must join the entity types that type's signature declares in
     * {@code edgeTypeMap}; a mismatched fact is dropped when {@code strictEdgeTypes} is set and renamed to
     * {@link #DEFAULT_EDGE_NAME} otherwise.
     *
     * @param clients the services
     * @param extractedEdges facts from {@link #extractEdges}, with endpoints already pointing at resolved entities
     * @param episode the episode being ingested
     * @param entities the resolved entities; endpoints not among them are loaded from storage (in the facts' group)
     * @param edgeTypes custom edge types by name
     * @param edgeTypeMap which custom edge types may join which entity labels
     * @param existingEdgesOverride extra duplicate candidates, added to the search results of facts with the same
     *     source and target (same direction) and group; may be {@code null}
     * @param strictEdgeTypes drop, rather than rename, facts that break their type's signature
     * @param invalidatedBy when given, filled with the id of each invalidated fact mapped to the ids of the resolved
     *     facts that invalidated it
     * @param cancellationToken cancels the call
     * @return all resolved facts (existing facts where a duplicate was found), the existing facts invalidated, and the
     *     resolved facts that are new to the graph
     */
    public static ResolvedEdges resolveExtractedEdges(GraphitiClients clients, List<EntityEdge> extractedEdges,
            EpisodicNode episode, List<EntityNode> entities, Map<String, Class<?>> edgeTypes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, List<EntityEdge> existingEdgesOverride,
            boolean strictEdgeTypes, Map<String, List<String>> invalidatedBy, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(extractedEdges, "extractedEdges");
        Objects.requireNonNull(episode, "episode");
        Objects.requireNonNull(entities, "entities");
        Objects.requireNonNull(edgeTypes, "edgeTypes");
        Objects.requireNonNull(edgeTypeMap, "edgeTypeMap");
        CancellationToken token = CancellationToken.orNone(cancellationToken);

        GraphDriver driver = clients.getDriver();
        EmbedderClient embedder = clients.getEmbedder();

        Map<String, EntityNode> uuidEntityMap = new HashMap<>();
        for (EntityNode entity : entities) {
            uuidEntityMap.put(entity.getUuid(), entity);
        }

        // Load endpoints that are not among the given entities, limited to the facts' group.
        List<String> referencedNodeUuids = new ArrayList<>();
        for (EntityEdge extractedEdge : extractedEdges) {
            for (String uuid : Arrays.asList(extractedEdge.getSourceNodeUuid(), extractedEdge.getTargetNodeUuid())) {
                if (!uuidEntityMap.containsKey(uuid) && !referencedNodeUuids.contains(uuid)) {
                    referencedNodeUuids.add(uuid);
                }
            }
        }
        if (!referencedNodeUuids.isEmpty()) {
            String edgeGroupId = extractedEdges.get(0).getGroupId();
            for (EntityNode node : driver.entityNodeOps().getByUuids(referencedNodeUuids)) {
                if (Objects.equals(node.getGroupId(), edgeGroupId)) {
                    uuidEntityMap.put(node.getUuid(), node);
                }
            }
        }

        // The custom edge types whose signature matches each fact's endpoints.
        List<Map<String, Class<?>>> edgeTypesLst = new ArrayList<>();
        for (EntityEdge edge : extractedEdges) {
            edgeTypesLst.add(edgeTypesForEndpoints(edge, uuidEntityMap, edgeTypes, edgeTypeMap));
        }
        SignedEdges kept = enforceEdgeTypeSignatures(extractedEdges, edgeTypesLst, edgeTypeMap, strictEdgeTypes);

        // Fast path: drop same-direction duplicates, and reverse-direction duplicates with the same name.
        Map<List<String>, EntityEdge> seen = new HashMap<>();
        List<EntityEdge> edges = new ArrayList<>();
        List<Map<String, Class<?>>> edgeTypesPerEdge = new ArrayList<>();
        for (int i = 0; i < kept.getEdges().size(); i++) {
            EntityEdge edge = kept.getEdges().get(i);
            String normalizedFact = DedupHelpers.normalizeStringExact(edge.getFact());
            List<String> key = Arrays.asList(edge.getSourceNodeUuid(), edge.getTargetNodeUuid(), normalizedFact);
            if (seen.containsKey(key)) {
                continue;
            }
            EntityEdge reverseEdge = seen.get(
                    Arrays.asList(edge.getTargetNodeUuid(), edge.getSourceNodeUuid(), normalizedFact));
            if (reverseEdge != null && reverseEdge.getName().equals(edge.getName())) {
                continue;
            }
            seen.put(key, edge);
            edges.add(edge);
            edgeTypesPerEdge.add(kept.getEdgeTypes().get(i));
        }

        createEntityEdgeEmbeddings(embedder, edges, token);

        // Duplicate candidates share the endpoints, in either direction. The endpoint filter narrows the search;
        // the post-filter drops self-loops it admits. Each search reuses the fact's embedding.
        List<Supplier<SearchResults>> relatedSearches = new ArrayList<>();
        for (EntityEdge edge : edges) {
            relatedSearches.add(() -> search(clients, edge, pairSearchFilter(edge), token));
        }
        List<SearchResults> relatedEdgesResults = Concurrency.semaphoreGather(relatedSearches,
                clients.getMaxCoroutines(), token);
        List<List<EntityEdge>> relatedEdgesLists = new ArrayList<>();
        for (int i = 0; i < edges.size(); i++) {
            relatedEdgesLists.add(samePairEdges(edges.get(i), relatedEdgesResults.get(i).getEdges()));
        }

        if (existingEdgesOverride != null && !existingEdgesOverride.isEmpty()) {
            Map<List<String>, List<EntityEdge>> overrideByPair = new LinkedHashMap<>();
            for (EntityEdge edge : existingEdgesOverride) {
                overrideByPair.computeIfAbsent(Arrays.asList(edge.getSourceNodeUuid(), edge.getTargetNodeUuid()),
                        k -> new ArrayList<>()).add(edge);
            }
            for (int i = 0; i < edges.size(); i++) {
                EntityEdge extractedEdge = edges.get(i);
                List<EntityEdge> relatedEdges = relatedEdgesLists.get(i);
                Set<String> existingUuids = new HashSet<>();
                for (EntityEdge e : relatedEdges) {
                    existingUuids.add(e.getUuid());
                }
                List<EntityEdge> overrides = overrideByPair.get(
                        Arrays.asList(extractedEdge.getSourceNodeUuid(), extractedEdge.getTargetNodeUuid()));
                if (overrides == null) {
                    continue;
                }
                for (EntityEdge edge : overrides) {
                    if (Objects.equals(edge.getGroupId(), extractedEdge.getGroupId())
                            && existingUuids.add(edge.getUuid())) {
                        relatedEdges.add(edge);
                    }
                }
            }
        }

        List<Supplier<SearchResults>> invalidationSearches = new ArrayList<>();
        for (EntityEdge edge : edges) {
            invalidationSearches.add(() -> search(clients, edge, SearchFilters.NONE, token));
        }
        List<SearchResults> invalidationResults = Concurrency.semaphoreGather(invalidationSearches,
                clients.getMaxCoroutines(), token);

        List<List<EntityEdge>> invalidationCandidates = new ArrayList<>();
        for (int i = 0; i < edges.size(); i++) {
            Set<String> relatedUuids = new HashSet<>();
            for (EntityEdge e : relatedEdgesLists.get(i)) {
                relatedUuids.add(e.getUuid());
            }
            List<EntityEdge> candidates = new ArrayList<>();
            for (EntityEdge e : invalidationResults.get(i).getEdges()) {
                if (!relatedUuids.contains(e.getUuid())) {
                    candidates.add(e);
                }
            }
            invalidationCandidates.add(candidates);
        }

        List<Supplier<DedupeResult>> dedupes = new ArrayList<>();
        for (int i = 0; i < edges.size(); i++) {
            int index = i;
            dedupes.add(() -> dedupeExtractedEdge(clients, edges.get(index), relatedEdgesLists.get(index),
                    invalidationCandidates.get(index), episode, edgeTypesPerEdge.get(index), token));
        }
        List<DedupeResult> dedupeResults = Concurrency.semaphoreGather(dedupes, clients.getMaxCoroutines(), token);

        List<EntityEdge> resolvedEdges = new ArrayList<>();
        List<EntityEdge> invalidatedEdges = new ArrayList<>();
        List<EntityEdge> newEdges = new ArrayList<>();
        for (int i = 0; i < edges.size(); i++) {
            EntityEdge resolvedEdge = dedupeResults.get(i).resolvedEdge;
            resolvedEdges.add(resolvedEdge);
            // A fact is new when it resolved to itself rather than to an existing fact.
            if (resolvedEdge.getUuid().equals(edges.get(i).getUuid())) {
                newEdges.add(resolvedEdge);
            }
        }

        for (DedupeResult result : dedupeResults) {
            if (result.invalidationCandidates == null) {
                continue;
            }
            List<EntityEdge> invalidated = applyTemporalInvalidation(result.resolvedEdge,
                    result.invalidationCandidates);
            invalidatedEdges.addAll(invalidated);
            if (invalidatedBy != null) {
                for (EntityEdge edge : invalidated) {
                    invalidatedBy.computeIfAbsent(edge.getUuid(), k -> new ArrayList<>())
                            .add(result.resolvedEdge.getUuid());
                }
            }
        }

        List<Runnable> embeddings = new ArrayList<>();
        embeddings.add(() -> createEntityEdgeEmbeddings(embedder, resolvedEdges, token));
        embeddings.add(() -> createEntityEdgeEmbeddings(embedder, invalidatedEdges, token));
        Concurrency.semaphoreGatherRun(embeddings, clients.getMaxCoroutines(), token);

        return new ResolvedEdges(resolvedEdges, invalidatedEdges, newEdges);
    }

    /**
     * The custom edge types whose signature in {@code edgeTypeMap} matches the labels of the fact's endpoints (each
     * endpoint also counts as {@code Entity}; an unknown endpoint is only {@code Entity}). Upstream
     * {@code _edge_types_for_endpoints}.
     */
    public static Map<String, Class<?>> edgeTypesForEndpoints(EntityEdge extractedEdge,
            Map<String, EntityNode> uuidEntityMap, Map<String, Class<?>> edgeTypes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap) {
        Objects.requireNonNull(extractedEdge, "extractedEdge");
        Objects.requireNonNull(uuidEntityMap, "uuidEntityMap");
        Objects.requireNonNull(edgeTypes, "edgeTypes");
        Objects.requireNonNull(edgeTypeMap, "edgeTypeMap");
        List<String> sourceLabels = labelsOf(uuidEntityMap.get(extractedEdge.getSourceNodeUuid()));
        List<String> targetLabels = labelsOf(uuidEntityMap.get(extractedEdge.getTargetNodeUuid()));

        Map<String, Class<?>> matching = new LinkedHashMap<>();
        for (String sourceLabel : sourceLabels) {
            for (String targetLabel : targetLabels) {
                List<String> typeNames = edgeTypeMap.get(EdgeTypeSignature.of(sourceLabel, targetLabel));
                if (typeNames == null) {
                    continue;
                }
                for (String typeName : typeNames) {
                    Class<?> typeModel = edgeTypes.get(typeName);
                    if (typeModel != null) {
                        matching.put(typeName, typeModel);
                    }
                }
            }
        }
        return matching;
    }

    private static List<String> labelsOf(EntityNode node) {
        List<String> labels = new ArrayList<>();
        if (node != null) {
            labels.addAll(node.getLabels());
        }
        labels.add(DedupHelpers.ENTITY_BASE_LABEL);
        return labels;
    }

    /**
     * Applies custom edge type signatures to extracted facts (upstream {@code enforce_edge_type_signatures}).
     *
     * <p>{@code edgeTypesLst.get(i)} holds the custom edge types whose signature matches the endpoints of
     * {@code extractedEdges.get(i)} (see {@link #edgeTypesForEndpoints}). A fact named after an edge type that declares
     * at least one signature in {@code edgeTypeMap}, but that is not in its matching set, breaks the signature: it is
     * dropped when {@code strictEdgeTypes} is set, and otherwise renamed to {@link #DEFAULT_EDGE_NAME} with its
     * attributes cleared. Facts named after a type with no declared signature pass unchanged, because such a type
     * applies between any entity types.
     *
     * @return the kept facts and their matching edge types, in input order
     */
    public static SignedEdges enforceEdgeTypeSignatures(List<EntityEdge> extractedEdges,
            List<Map<String, Class<?>>> edgeTypesLst, Map<EdgeTypeSignature, List<String>> edgeTypeMap,
            boolean strictEdgeTypes) {
        Objects.requireNonNull(extractedEdges, "extractedEdges");
        Objects.requireNonNull(edgeTypesLst, "edgeTypesLst");
        Objects.requireNonNull(edgeTypeMap, "edgeTypeMap");
        if (extractedEdges.size() != edgeTypesLst.size()) {
            throw new IllegalArgumentException("Each edge needs its list of matching edge types.");
        }
        Set<String> signedEdgeTypes = new HashSet<>();
        for (List<String> names : edgeTypeMap.values()) {
            signedEdgeTypes.addAll(names);
        }
        List<EntityEdge> keptEdges = new ArrayList<>();
        List<Map<String, Class<?>>> keptEdgeTypes = new ArrayList<>();
        for (int i = 0; i < extractedEdges.size(); i++) {
            EntityEdge extractedEdge = extractedEdges.get(i);
            Map<String, Class<?>> matchingEdgeTypes = edgeTypesLst.get(i);
            if (signedEdgeTypes.contains(extractedEdge.getName())
                    && !matchingEdgeTypes.containsKey(extractedEdge.getName())) {
                if (strictEdgeTypes) {
                    continue;
                }
                extractedEdge.setName(DEFAULT_EDGE_NAME);
                extractedEdge.getAttributes().clear();
            }
            keptEdges.add(extractedEdge);
            keptEdgeTypes.add(matchingEdgeTypes);
        }
        return new SignedEdges(keptEdges, keptEdgeTypes);
    }

    /**
     * Expires the resolved fact and any candidate it contradicts (upstream {@code _apply_temporal_invalidation}).
     *
     * <p>Every check compares dates, so date the fact first. A fact that arrived with an end date is expired at once.
     * Otherwise, if a candidate starts later than the fact, the fact is the outdated one: it ends when the earliest
     * such candidate starts, and is expired. Then {@link #resolveEdgeContradictions} closes the candidates.
     * {@code invalidationCandidates} is sorted in place by start date (undated last), stably.
     *
     * @return the candidates this fact invalidated
     */
    public static List<EntityEdge> applyTemporalInvalidation(EntityEdge resolvedEdge,
            List<EntityEdge> invalidationCandidates) {
        Objects.requireNonNull(resolvedEdge, "resolvedEdge");
        Objects.requireNonNull(invalidationCandidates, "invalidationCandidates");
        OffsetDateTime now = DateTimeUtils.utcNow();

        // The fact arrived with an end date, so it is already historical.
        if (resolvedEdge.getInvalidAt() != null && resolvedEdge.getExpiredAt() == null) {
            resolvedEdge.setExpiredAt(now);
        }

        // A candidate that starts later supersedes this fact, so expire this one instead.
        if (resolvedEdge.getExpiredAt() == null) {
            List<EntityEdge> sorted = new ArrayList<>(invalidationCandidates);
            sorted.sort(Comparator.comparing((EntityEdge c) -> c.getValidAt() == null)
                    .thenComparing((EntityEdge c) -> c.getValidAt() == null ? null : c.getValidAt().toInstant(),
                            Comparator.nullsLast(Comparator.naturalOrder())));
            for (int i = 0; i < sorted.size(); i++) {
                invalidationCandidates.set(i, sorted.get(i));
            }
            for (EntityEdge candidate : invalidationCandidates) {
                if (candidate.getValidAt() != null && resolvedEdge.getValidAt() != null
                        && candidate.getValidAt().isAfter(resolvedEdge.getValidAt())) {
                    resolvedEdge.setInvalidAt(candidate.getValidAt());
                    resolvedEdge.setExpiredAt(now);
                    break;
                }
            }
        }
        return resolveEdgeContradictions(resolvedEdge, invalidationCandidates);
    }

    /**
     * Closes the candidates the resolved fact supersedes (upstream {@code resolve_edge_contradictions}).
     *
     * <p>A candidate that ended at or before the fact started, or started at or after the fact ended, does not
     * conflict. A candidate that started before the fact gets the fact's start as its end, and is expired (keeping an
     * earlier expiry). Undated candidates are left alone.
     *
     * @return the candidates closed
     */
    public static List<EntityEdge> resolveEdgeContradictions(EntityEdge resolvedEdge,
            List<EntityEdge> invalidationCandidates) {
        Objects.requireNonNull(resolvedEdge, "resolvedEdge");
        Objects.requireNonNull(invalidationCandidates, "invalidationCandidates");
        List<EntityEdge> invalidatedEdges = new ArrayList<>();
        for (EntityEdge edge : invalidationCandidates) {
            OffsetDateTime edgeInvalidAt = edge.getInvalidAt();
            OffsetDateTime resolvedValidAt = resolvedEdge.getValidAt();
            OffsetDateTime edgeValidAt = edge.getValidAt();
            OffsetDateTime resolvedInvalidAt = resolvedEdge.getInvalidAt();

            if ((edgeInvalidAt != null && resolvedValidAt != null && !edgeInvalidAt.isAfter(resolvedValidAt))
                    || (edgeValidAt != null && resolvedInvalidAt != null
                            && !resolvedInvalidAt.isAfter(edgeValidAt))) {
                continue;
            }
            if (edgeValidAt != null && resolvedValidAt != null && edgeValidAt.isBefore(resolvedValidAt)) {
                edge.setInvalidAt(resolvedEdge.getValidAt());
                if (edge.getExpiredAt() == null) {
                    edge.setExpiredAt(DateTimeUtils.utcNow());
                }
                invalidatedEdges.add(edge);
            }
        }
        return invalidatedEdges;
    }

    /**
     * Fully resolves one fact on its own: deduplicates it against {@code relatedEdges}, dates it, then applies its
     * contradictions (upstream {@code resolve_extracted_edge}).
     *
     * @param clients the services; LLM calls use its prompt library and routing
     * @param extractedEdge the new fact
     * @param relatedEdges duplicate candidates: facts with the same endpoints
     * @param existingEdges further facts that may be contradicted
     * @param episode the episode being ingested
     * @param edgeTypeCandidates custom edge types allowed for this fact's endpoints, or {@code null}. When given and
     *     the fact's type is not among them, its attributes are cleared.
     * @param cancellationToken cancels the call
     * @return the resolved fact (an existing one when a duplicate was found), the facts it invalidated, and the
     *     duplicates found
     */
    public static ResolvedEdge resolveExtractedEdge(GraphitiClients clients, EntityEdge extractedEdge,
            List<EntityEdge> relatedEdges, List<EntityEdge> existingEdges, EpisodicNode episode,
            Map<String, Class<?>> edgeTypeCandidates, CancellationToken cancellationToken) {
        DedupeResult result = dedupeExtractedEdge(clients, extractedEdge, relatedEdges, existingEdges, episode,
                edgeTypeCandidates, cancellationToken);
        if (result.invalidationCandidates == null) {
            return new ResolvedEdge(result.resolvedEdge, new ArrayList<>(), result.duplicateEdges);
        }
        List<EntityEdge> invalidated = applyTemporalInvalidation(result.resolvedEdge, result.invalidationCandidates);
        return new ResolvedEdge(result.resolvedEdge, invalidated, result.duplicateEdges);
    }

    /**
     * Finds facts between source and target that are already marked {@code IS_DUPLICATE_OF} and returns only the pairs
     * that are not (upstream {@code filter_existing_duplicate_of_edges}).
     *
     * <p>Upstream runs one Cypher query; this asks {@code EntityEdgeOperations.getBetweenNodes} per pair (source to
     * target only) and checks the fact names. Pairs with the same ids collapse to one, keeping the last pair's nodes at
     * the first pair's position, as a Python dict does.
     *
     * @param driver storage
     * @param duplicatesNodeTuples (duplicate, canonical) entity pairs
     * @return the pairs with no {@code IS_DUPLICATE_OF} fact yet
     */
    public static List<NodePair> filterExistingDuplicateOfEdges(GraphDriver driver,
            List<NodePair> duplicatesNodeTuples) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(duplicatesNodeTuples, "duplicatesNodeTuples");
        Map<List<String>, NodePair> duplicateNodesMap = new LinkedHashMap<>();
        for (NodePair pair : duplicatesNodeTuples) {
            duplicateNodesMap.put(Arrays.asList(pair.getExtracted().getUuid(), pair.getResolved().getUuid()), pair);
        }
        List<NodePair> remaining = new ArrayList<>();
        for (Map.Entry<List<String>, NodePair> entry : duplicateNodesMap.entrySet()) {
            List<EntityEdge> between = driver.entityEdgeOps().getBetweenNodes(entry.getKey().get(0),
                    entry.getKey().get(1));
            boolean marked = false;
            for (EntityEdge edge : between) {
                if (IS_DUPLICATE_OF_EDGE_NAME.equals(edge.getName())) {
                    marked = true;
                    break;
                }
            }
            if (!marked) {
                remaining.add(entry.getValue());
            }
        }
        return remaining;
    }

    /**
     * Embeds the fact text of each edge that has one (upstream {@code create_entity_edge_embeddings}, from
     * {@code edges.py}).
     *
     * @throws IllegalStateException the embedder returned the wrong number of vectors
     */
    public static void createEntityEdgeEmbeddings(EmbedderClient embedder, List<EntityEdge> edges,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(embedder, "embedder");
        Objects.requireNonNull(edges, "edges");
        List<EntityEdge> filtered = new ArrayList<>();
        List<String> facts = new ArrayList<>();
        for (EntityEdge e : edges) {
            if (e.getFact() != null && !e.getFact().isEmpty()) {
                filtered.add(e);
                facts.add(e.getFact());
            }
        }
        if (filtered.isEmpty()) {
            return;
        }
        List<float[]> embeddings = embedder.createBatch(facts, CancellationToken.orNone(cancellationToken));
        if (embeddings.size() != filtered.size()) {
            throw new IllegalStateException("The embedder returned " + embeddings.size() + " embeddings for "
                    + filtered.size() + " facts.");
        }
        for (int i = 0; i < filtered.size(); i++) {
            filtered.get(i).setFactEmbedding(embeddings.get(i));
        }
    }

    /**
     * Restricts an edge search to the fact's endpoints, either direction (upstream {@code _pair_search_filter}).
     * {@code source IN {a, b} AND target IN {a, b}} also admits self-loops on either endpoint; {@link #samePairEdges}
     * drops them.
     */
    public static SearchFilters pairSearchFilter(EntityEdge edge) {
        List<String> endpoints = Arrays.asList(edge.getSourceNodeUuid(), edge.getTargetNodeUuid());
        return SearchFilters.builder().edgeSourceNodeUuids(endpoints).edgeTargetNodeUuids(endpoints).build();
    }

    /**
     * Keeps only facts between the extracted fact's endpoints, either direction (upstream {@code _same_pair_edges}).
     */
    public static List<EntityEdge> samePairEdges(EntityEdge extractedEdge, List<EntityEdge> candidates) {
        String s = extractedEdge.getSourceNodeUuid();
        String t = extractedEdge.getTargetNodeUuid();
        List<EntityEdge> result = new ArrayList<>();
        for (EntityEdge edge : candidates) {
            boolean forward = edge.getSourceNodeUuid().equals(s) && edge.getTargetNodeUuid().equals(t);
            boolean reverse = edge.getSourceNodeUuid().equals(t) && edge.getTargetNodeUuid().equals(s);
            if (forward || reverse) {
                result.add(edge);
            }
        }
        return result;
    }

    /**
     * The outcome of {@link #dedupeExtractedEdge}. {@code invalidationCandidates} is {@code null} when the fact took an
     * early return and must skip contradiction entirely; an empty list means "no candidates, but still run the
     * checks".
     */
    static final class DedupeResult {
        final EntityEdge resolvedEdge;
        final List<EntityEdge> duplicateEdges;
        final List<EntityEdge> invalidationCandidates;

        DedupeResult(EntityEdge resolvedEdge, List<EntityEdge> duplicateEdges,
                List<EntityEdge> invalidationCandidates) {
            this.resolvedEdge = resolvedEdge;
            this.duplicateEdges = duplicateEdges;
            this.invalidationCandidates = invalidationCandidates;
        }
    }

    /**
     * Deduplicates an extracted fact and gathers the facts it may contradict, stopping before contradiction so the
     * caller can invalidate after dating (upstream {@code _dedupe_extracted_edge}).
     */
    static DedupeResult dedupeExtractedEdge(GraphitiClients clients, EntityEdge extractedEdge,
            List<EntityEdge> relatedEdges, List<EntityEdge> existingEdges, EpisodicNode episode,
            Map<String, Class<?>> edgeTypeCandidates, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(extractedEdge, "extractedEdge");
        Objects.requireNonNull(relatedEdges, "relatedEdges");
        Objects.requireNonNull(existingEdges, "existingEdges");
        Objects.requireNonNull(episode, "episode");
        Logger logger = clients.getLlmClient().getLogger();

        // Nothing to compare against: no duplicate and nothing to contradict.
        if (relatedEdges.isEmpty() && existingEdges.isEmpty()) {
            // Still extract custom attributes and timestamps.
            Class<?> model = edgeTypeCandidates != null && !edgeTypeCandidates.isEmpty()
                    ? edgeTypeCandidates.get(extractedEdge.getName()) : null;
            if (model != null && !EntityTypesUtils.getFields(model).isEmpty()) {
                extractEdgeAttributes(clients, extractedEdge, episode, model, cancellationToken);
            }
            extractEdgeTimestamps(clients, extractedEdge, episode, cancellationToken);
            return new DedupeResult(extractedEdge, new ArrayList<>(), null);
        }

        // Fast path: the same fact text between the same endpoints (same direction) already exists.
        String normalizedFact = DedupHelpers.normalizeStringExact(extractedEdge.getFact());
        for (EntityEdge edge : relatedEdges) {
            if (edge.getSourceNodeUuid().equals(extractedEdge.getSourceNodeUuid())
                    && edge.getTargetNodeUuid().equals(extractedEdge.getTargetNodeUuid())
                    && DedupHelpers.normalizeStringExact(edge.getFact()).equals(normalizedFact)) {
                appendEpisodeProvenance(edge, extractedEdge, episode);
                return new DedupeResult(edge, new ArrayList<>(), null);
            }
        }

        // Continuous indexing: invalidation candidates start where duplicate candidates end.
        List<Map<String, Object>> relatedEdgesContext = new ArrayList<>();
        for (int i = 0; i < relatedEdges.size(); i++) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("idx", i);
            entry.put("fact", relatedEdges.get(i).getFact());
            relatedEdgesContext.add(entry);
        }
        int invalidationIdxOffset = relatedEdges.size();
        List<Map<String, Object>> invalidationContext = new ArrayList<>();
        for (int i = 0; i < existingEdges.size(); i++) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("idx", invalidationIdxOffset + i);
            entry.put("fact", existingEdges.get(i).getFact());
            invalidationContext.add(entry);
        }

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("existing_edges", relatedEdgesContext);
        context.put("new_edge", extractedEdge.getFact());
        context.put("edge_invalidation_candidates", invalidationContext);

        EdgeDuplicate response = clients.completePromptAs(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, context,
                EdgeDuplicate.class, ModelSize.SMALL, null, null, false, cancellationToken);
        List<Integer> duplicateFacts = response.getDuplicateFacts() == null ? Collections.emptyList()
                : response.getDuplicateFacts();
        List<Integer> contradictedFacts = response.getContradictedFacts() == null ? Collections.emptyList()
                : response.getContradictedFacts();

        List<String> invalidDuplicates = new ArrayList<>();
        List<Integer> duplicateFactIds = new ArrayList<>();
        for (int i : duplicateFacts) {
            if (i < 0 || i >= relatedEdges.size()) {
                invalidDuplicates.add(Integer.toString(i));
            } else {
                duplicateFactIds.add(i);
            }
        }
        if (!invalidDuplicates.isEmpty()) {
            logger.warn("LLM returned invalid duplicate_facts idx values [{}] (valid range: 0-{} for EXISTING FACTS)",
                    String.join(", ", invalidDuplicates), relatedEdges.size() - 1);
        }

        EntityEdge resolvedEdge = duplicateFactIds.isEmpty() ? extractedEdge : relatedEdges.get(duplicateFactIds.get(0));
        if (!duplicateFactIds.isEmpty()) {
            appendEpisodeProvenance(resolvedEdge, extractedEdge, episode);
        }

        // Contradictions use the continuous index across both lists.
        List<EntityEdge> invalidationCandidates = new ArrayList<>();
        int maxValidIdx = relatedEdges.size() + existingEdges.size() - 1;
        List<String> invalidContradictions = new ArrayList<>();
        for (int i : contradictedFacts) {
            if (i < 0 || i > maxValidIdx) {
                invalidContradictions.add(Integer.toString(i));
            }
        }
        if (!invalidContradictions.isEmpty()) {
            logger.warn("LLM returned invalid contradicted_facts idx values [{}] (valid range: 0-{})",
                    String.join(", ", invalidContradictions), maxValidIdx);
        }
        for (int idx : contradictedFacts) {
            if (idx >= 0 && idx < relatedEdges.size()) {
                invalidationCandidates.add(relatedEdges.get(idx));
            } else if (idx >= invalidationIdxOffset && idx <= maxValidIdx) {
                invalidationCandidates.add(existingEdges.get(idx - invalidationIdxOffset));
            }
        }

        // Structured attributes only when the fact's name is a custom type allowed for these endpoints.
        Class<?> edgeModel = edgeTypeCandidates != null && !edgeTypeCandidates.isEmpty()
                ? edgeTypeCandidates.get(resolvedEdge.getName()) : null;
        if (edgeModel != null && !EntityTypesUtils.getFields(edgeModel).isEmpty()) {
            extractEdgeAttributes(clients, resolvedEdge, episode, edgeModel, cancellationToken);
        } else if (edgeTypeCandidates != null) {
            // A schema map was given but this relation has no model: clear attributes from a prior schema. Without a
            // map (add_triplet), the caller's attributes stay.
            resolvedEdge.getAttributes().clear();
        }

        // Date new facts; duplicates keep their timestamps.
        if (resolvedEdge.getUuid().equals(extractedEdge.getUuid())) {
            extractEdgeTimestamps(clients, resolvedEdge, episode, cancellationToken);
        }

        List<EntityEdge> duplicateEdges = new ArrayList<>();
        for (int idx : duplicateFactIds) {
            duplicateEdges.add(relatedEdges.get(idx));
        }
        return new DedupeResult(resolvedEdge, duplicateEdges, invalidationCandidates);
    }

    private static void appendEpisodeProvenance(EntityEdge resolved, EntityEdge extractedEdge, EpisodicNode episode) {
        List<String> toAdd = new ArrayList<>(extractedEdge.getEpisodes());
        toAdd.add(episode.getUuid());
        for (String episodeUuid : toAdd) {
            if (!resolved.getEpisodes().contains(episodeUuid)) {
                resolved.getEpisodes().add(episodeUuid);
            }
        }
    }

    /**
     * Extracts {@code valid_at} / {@code invalid_at} for a fact with one small LLM call (upstream
     * {@code _extract_edge_timestamps}). Modifies the fact in place. Skipped when the fact already has a timestamp or
     * there is no reference time (the fact's, else the episode's). A failed call is logged and ignored; a call the
     * model call gate refuses is not ({@link ModelCallRefusedException}).
     */
    static void extractEdgeTimestamps(GraphitiClients clients, EntityEdge edge, EpisodicNode episode,
            CancellationToken cancellationToken) {
        if (edge.getValidAt() != null || edge.getInvalidAt() != null) {
            return;
        }
        OffsetDateTime reference = DateTimeUtils.ensureUtc(edge.getReferenceTime() != null ? edge.getReferenceTime()
                : episode == null ? null : episode.getValidAt());
        if (reference == null) {
            return;
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("fact", edge.getFact());
        context.put("reference_time", PythonText.isoFormat(reference));
        try {
            EdgeTimestamps timestamps = clients.completePromptAs(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, context,
                    EdgeTimestamps.class, ModelSize.SMALL, null, null, false, cancellationToken);
            TemporalEdgeUtils.applyExtractedTimestamps(edge, timestamps.getValidAt(), timestamps.getInvalidAt(),
                    reference);
        } catch (CancellationException | ModelCallRefusedException e) {
            throw e;
        } catch (RuntimeException e) {
            clients.getLlmClient().getLogger().warn("Failed to extract timestamps for edge {}", edge.getUuid(), e);
        }
    }

    private static void extractEdgeAttributes(GraphitiClients clients, EntityEdge edge, EpisodicNode episode,
            Class<?> edgeModel, CancellationToken cancellationToken) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("fact", edge.getFact());
        context.put("reference_time", episode == null ? null : episode.getValidAt());
        context.put("existing_attributes", edge.getAttributes());
        JsonNode response = clients.completePrompt(PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES, context, edgeModel,
                ModelSize.SMALL, null, null, true, cancellationToken);
        Map<String, Object> merged = AttributeUtils.applyCappedAttributes(AttributeUtils.fromJsonResponse(response),
                edgeModel, new LinkedHashMap<>(edge.getAttributes()), AttributeUtils.MergeMode.REPLACE,
                AttributeUtils.DEFAULT_ATTRIBUTE_MAX_LENGTH, PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES,
                edge.getUuid(), edge.getGroupId(), clients.getLogger()).getAttributes();
        edge.getAttributes().clear();
        edge.getAttributes().putAll(merged);
    }

    private static SearchResults search(GraphitiClients clients, EntityEdge edge, SearchFilters searchFilter,
            CancellationToken cancellationToken) {
        return SearchEngine.search(clients.getDriver(), clients.getEmbedder(), clients.getCrossEncoder(),
                edge.getFact(), Collections.singletonList(edge.getGroupId()),
                SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF, searchFilter, null, null, edge.getFactEmbedding(),
                clients.getMaxCoroutines(), null, cancellationToken);
    }
}
