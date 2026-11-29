// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/node_operations.py and create_entity_node_embeddings in
// graphiti_core/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.utils.Unicode15;
import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.llm.ResponseModelSchema;
import com.tekthar.graphiti.maintenance.DedupHelpers.DedupCandidateIndexes;
import com.tekthar.graphiti.maintenance.DedupHelpers.DedupResolutionState;
import com.tekthar.graphiti.maintenance.DedupHelpers.IdentityKey;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.ExtractedEntities;
import com.tekthar.graphiti.prompts.ExtractedEntity;
import com.tekthar.graphiti.prompts.NodeDuplicate;
import com.tekthar.graphiti.prompts.NodeResolutions;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.prompts.PythonText;
import com.tekthar.graphiti.prompts.SummarizedEntities;
import com.tekthar.graphiti.prompts.SummarizedEntity;
import com.tekthar.graphiti.search.SearchFilters;
import com.tekthar.graphiti.utils.Concurrency;
import com.tekthar.graphiti.utils.DateTimeUtils;
import com.tekthar.graphiti.utils.TextUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;

/**
 * The entity side of ingestion: extraction, deduplication, attribute extraction and summaries (upstream
 * {@code node_operations}).
 *
 * <p>Custom entity types are a map from type name to a class (see {@link EntityTypesUtils} and
 * {@code docs/custom-types.md}); pass an insertion-ordered map, since the order is shown to the LLM. Where upstream
 * takes an episode or a list of episodes, these functions take a list: a single episode is a one-element list, which
 * renders exactly as upstream renders a single episode.
 *
 * <p>Entities never merge across groups. Every candidate search is scoped to the extracted node's group, as upstream;
 * in addition, {@code existingNodesOverride} candidates from another group are ignored and an LLM choice of a candidate
 * from another group is treated as "no duplicate" (upstream does not check either case).
 */
public final class NodeOperations {
    /** Upstream {@code MAX_NODES}: the most entities summarised in one LLM call. */
    public static final int MAX_NODES = 30;

    /** Upstream {@code NODE_DEDUP_CANDIDATE_LIMIT}: candidates per lookup. */
    public static final int NODE_DEDUP_CANDIDATE_LIMIT = 15;

    /** Upstream {@code NODE_DEDUP_COSINE_MIN_SCORE}: the similarity a semantic candidate needs. */
    public static final double NODE_DEDUP_COSINE_MIN_SCORE = 0.6;

    private static final int DEDUPE_NODES_MAX_TOKENS = 16384;

    private static final String DEFAULT_ENTITY_TYPE_DESCRIPTION =
            "A specific, identifiable entity that does not fit any of the other listed types. Must still be a concrete, "
                    + "meaningful thing — specific enough to be uniquely identifiable. GOOD: a named entity not covered by "
                    + "the other types. BAD: \"luck\", \"ideas\", \"tomorrow\", \"things\", \"them\", \"everybody\", \"a "
                    + "sense of wonder\", \"great times\". When in doubt, do not extract the entity.";

    private static final String EPISODE_ATTRIBUTION_INSTRUCTION =
            "\n7. **Episode Attribution**: The content contains multiple episodes labeled [Episode 0], [Episode 1], etc. "
                    + "Each episode header includes a timestamp indicating when that episode occurred. For each "
                    + "extracted entity, set `episode_indices` to the 0-based list of episode numbers where that entity "
                    + "is mentioned. An entity appearing in Episodes 0 and 2 should have `episode_indices: [0, 2]`.";

    private NodeOperations() {
    }

    /** Decides whether an entity's summary should be (re)generated (upstream {@code NodeSummaryFilter}). */
    @FunctionalInterface
    public interface NodeSummaryFilter {
        /** {@code true} to summarise the node. */
        boolean shouldSummarize(EntityNode node);
    }

    /** New entities and, for each, the 0-based indexes of the episodes it came from. */
    public static final class ExtractedNodes {
        private final List<EntityNode> nodes;
        private final Map<String, List<Integer>> nodeEpisodeIndexMap;

        public ExtractedNodes(List<EntityNode> nodes, Map<String, List<Integer>> nodeEpisodeIndexMap) {
            this.nodes = nodes;
            this.nodeEpisodeIndexMap = nodeEpisodeIndexMap;
        }

        /** The entities. */
        public List<EntityNode> getNodes() {
            return nodes;
        }

        /** Entity id to the 0-based positions of its episodes. */
        public Map<String, List<Integer>> getNodeEpisodeIndexMap() {
            return nodeEpisodeIndexMap;
        }
    }

    /** The outcome of {@link #resolveExtractedNodes}. */
    public static final class ResolvedNodes {
        private final List<EntityNode> resolvedNodes;
        private final Map<String, String> uuidMap;
        private final List<NodePair> duplicatePairs;

        public ResolvedNodes(List<EntityNode> resolvedNodes, Map<String, String> uuidMap,
                List<NodePair> duplicatePairs) {
            this.resolvedNodes = resolvedNodes;
            this.uuidMap = uuidMap;
            this.duplicatePairs = duplicatePairs;
        }

        /** The resolved node for each extracted node, in order. */
        public List<EntityNode> getResolvedNodes() {
            return resolvedNodes;
        }

        /** Extracted id to resolved id. */
        public Map<String, String> getUuidMap() {
            return uuidMap;
        }

        /** The (extracted, canonical) pairs that were merged. */
        public List<NodePair> getDuplicatePairs() {
            return duplicatePairs;
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Extraction
    // ------------------------------------------------------------------------------------------------------------

    /** Extracts entities from one episode. See {@link #extractNodes(GraphitiClients, List, List, Map, List, String,
     * CancellationToken)}. */
    public static ExtractedNodes extractNodes(GraphitiClients clients, EpisodicNode episode,
            List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes, List<String> excludedEntityTypes,
            String customExtractionInstructions, CancellationToken cancellationToken) {
        Objects.requireNonNull(episode, "episode");
        return extractNodes(clients, Collections.singletonList(episode), previousEpisodes, entityTypes,
                excludedEntityTypes, customExtractionInstructions, cancellationToken);
    }

    /**
     * Extracts entities from one or more episodes with one LLM call (upstream {@code extract_nodes}). Several episodes
     * are concatenated with {@code [Episode N]} headers; the first one supplies the source type, group and timestamp.
     *
     * @param clients the services
     * @param episodes the episodes; at least one
     * @param previousEpisodes earlier episodes, for context
     * @param entityTypes custom entity types by name, or {@code null}
     * @param excludedEntityTypes type names (including {@code Entity}) not to extract, or {@code null}
     * @param customExtractionInstructions extra instructions for the prompt, or {@code null}
     * @param cancellationToken cancels the call
     * @return the new, unresolved entities (exact same-name duplicates collapsed) and, for each, the 0-based indexes
     *     of the episodes it came from
     */
    public static ExtractedNodes extractNodes(GraphitiClients clients, List<EpisodicNode> episodes,
            List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes, List<String> excludedEntityTypes,
            String customExtractionInstructions, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(episodes, "episodes");
        Objects.requireNonNull(previousEpisodes, "previousEpisodes");
        if (episodes.isEmpty()) {
            throw new IllegalArgumentException("At least one episode is required.");
        }
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        token.throwIfCancellationRequested();
        EpisodicNode primaryEpisode = episodes.get(0);
        long start = System.nanoTime();

        List<Map<String, Object>> entityTypesContext =
                filterEntityTypesContext(buildEntityTypesContext(entityTypes), excludedEntityTypes);
        if (entityTypesContext.isEmpty()) {
            MaintenanceLog.noEntityTypesAfterExclusions(clients.getLogger());
            return new ExtractedNodes(new ArrayList<>(), new LinkedHashMap<>());
        }

        String episodeAttribution = episodes.size() > 1 ? EPISODE_ATTRIBUTION_INSTRUCTION : "";

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("episode_content", TextUtils.concatenateEpisodes(episodes));
        context.put("episode_timestamp", PythonText.isoFormat(primaryEpisode.getValidAt()));
        context.put("previous_episodes", previousEpisodesContext(previousEpisodes));
        context.put("custom_extraction_instructions",
                (customExtractionInstructions == null ? "" : customExtractionInstructions) + episodeAttribution);
        context.put("entity_types", entityTypesContext);
        context.put("source_description", primaryEpisode.getSourceDescription());

        List<ExtractedEntity> extractedEntities = extractNodesSingle(clients, primaryEpisode, context, token);

        List<ExtractedEntity> filteredEntities = new ArrayList<>();
        for (ExtractedEntity e : extractedEntities) {
            if (!PythonText.strip(e.getName()).isEmpty()) {
                filteredEntities.add(e);
            }
        }
        MaintenanceLog.extractedEntities(clients.getLogger(), filteredEntities.size(),
                (System.nanoTime() - start) / 1e6);

        Map<String, List<Integer>> nodeEpisodeIndexMap = new LinkedHashMap<>();
        List<EntityNode> extractedNodes = createEntityNodes(filteredEntities, entityTypesContext, excludedEntityTypes,
                episodes, nodeEpisodeIndexMap);
        extractedNodes = collapseExactDuplicateExtractedNodes(extractedNodes, nodeEpisodeIndexMap);
        return new ExtractedNodes(extractedNodes, nodeEpisodeIndexMap);
    }

    /**
     * The prompt's ENTITY TYPES: {@code Entity} as id 0, then each custom type in order, with its description
     * (upstream {@code _build_entity_types_context}).
     */
    static List<Map<String, Object>> buildEntityTypesContext(Map<String, Class<?>> entityTypes) {
        List<Map<String, Object>> context = new ArrayList<>();
        Map<String, Object> base = new LinkedHashMap<>();
        base.put("entity_type_id", 0);
        base.put("entity_type_name", DedupHelpers.ENTITY_BASE_LABEL);
        base.put("entity_type_description", DEFAULT_ENTITY_TYPE_DESCRIPTION);
        context.add(base);
        if (entityTypes != null) {
            int i = 0;
            for (Map.Entry<String, Class<?>> entry : entityTypes.entrySet()) {
                Map<String, Object> type = new LinkedHashMap<>();
                type.put("entity_type_id", i + 1);
                type.put("entity_type_name", entry.getKey());
                type.put("entity_type_description", EntityTypesUtils.getDescription(entry.getValue()));
                context.add(type);
                i++;
            }
        }
        return context;
    }

    /**
     * Removes excluded types from the ENTITY TYPES context and renumbers the rest from 0 (upstream
     * {@code _filter_entity_types_context}).
     */
    static List<Map<String, Object>> filterEntityTypesContext(List<Map<String, Object>> entityTypesContext,
            List<String> excludedEntityTypes) {
        if (excludedEntityTypes == null || excludedEntityTypes.isEmpty()) {
            return entityTypesContext;
        }
        Set<String> excluded = new HashSet<>(excludedEntityTypes);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> t : entityTypesContext) {
            Object name = t.get("entity_type_name");
            if (name instanceof String && excluded.contains(name)) {
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<>(t);
            copy.put("entity_type_id", result.size());
            result.add(copy);
        }
        return result;
    }

    /**
     * The description of the node's first custom-type label, or {@code Default Entity Type} (upstream
     * {@code _get_entity_type_description}).
     */
    static String getEntityTypeDescription(List<String> labels, Map<String, Class<?>> entityTypes) {
        Class<?> typeModel = null;
        if (entityTypes != null) {
            for (String label : labels) {
                if (entityTypes.containsKey(label)) {
                    typeModel = entityTypes.get(label);
                    break;
                }
            }
        }
        String description = typeModel == null ? null : EntityTypesUtils.getDescription(typeModel);
        return description == null || description.isEmpty() ? "Default Entity Type" : description;
    }

    /**
     * A short type description for summary prompts: the first paragraph, at most three sentences (upstream
     * {@code _truncate_type_description}). Drops GOOD/BAD examples meant for extraction.
     */
    static String truncateTypeDescription(String docstring) {
        List<String> paragraphLines = new ArrayList<>();
        for (String line : pythonSplitLines(docstring)) {
            if (PythonText.strip(line).isEmpty()) {
                if (!paragraphLines.isEmpty()) {
                    break;
                }
                continue;
            }
            paragraphLines.add(line);
        }
        List<String> stripped = new ArrayList<>();
        for (String line : paragraphLines) {
            stripped.add(PythonText.strip(line));
        }
        String remaining = String.join(" ", stripped);
        List<String> sentences = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            int idx = findSentenceEnd(remaining);
            if (idx == -1) {
                sentences.add(remaining);
                remaining = "";
                break;
            }
            sentences.add(remaining.substring(0, idx + 1));
            remaining = lstrip(remaining.substring(idx + 1));
        }
        return PythonText.strip(String.join(" ", sentences));
    }

    /**
     * The index of the first sentence end: {@code .}, {@code !} or {@code ?} at the end of the text or followed by a
     * space and an uppercase letter; -1 if none (upstream {@code _find_sentence_end}).
     */
    static int findSentenceEnd(String text) {
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (c != '.' && c != '!' && c != '?') {
                continue;
            }
            if (i + 1 >= n) {
                return i;
            }
            if (text.charAt(i + 1) == ' ' && i + 2 < n && Unicode15.isUpperCase(text.codePointAt(i + 2))) {
                return i;
            }
        }
        return -1;
    }

    private static List<ExtractedEntity> extractNodesSingle(GraphitiClients clients, EpisodicNode episode,
            Map<String, Object> context, CancellationToken cancellationToken) {
        String promptName;
        switch (episode.getSource()) {
            case MESSAGE:
                promptName = PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE;
                break;
            case JSON:
                promptName = PromptNames.EXTRACT_NODES_EXTRACT_JSON;
                break;
            default:
                promptName = PromptNames.EXTRACT_NODES_EXTRACT_TEXT;
                break;
        }
        ExtractedEntities response = clients.completePromptAs(promptName, context, ExtractedEntities.class, null,
                episode.getGroupId(), null, false, cancellationToken);
        return response.getEntities() == null ? Collections.emptyList() : response.getEntities();
    }

    /**
     * Turns extracted entities into new nodes labelled {@code Entity} plus their type, skipping excluded types, and
     * maps each to its episode indexes in {@code indexMap} (out-of-range indexes dropped; none left means all
     * episodes) (upstream {@code _create_entity_nodes}). Upstream builds the labels from a Python set, so their order
     * varies between runs; here it is always {@code Entity} first.
     */
    static List<EntityNode> createEntityNodes(List<ExtractedEntity> extractedEntities,
            List<Map<String, Object>> entityTypesContext, List<String> excludedEntityTypes,
            List<EpisodicNode> episodes, Map<String, List<Integer>> indexMap) {
        EpisodicNode primaryEpisode = episodes.get(0);
        List<EntityNode> nodes = new ArrayList<>();
        for (ExtractedEntity extracted : extractedEntities) {
            int typeId = extracted.getEntityTypeId();
            String typeName = typeId >= 0 && typeId < entityTypesContext.size()
                    ? PythonText.str(entityTypesContext.get(typeId).get("entity_type_name"))
                    : DedupHelpers.ENTITY_BASE_LABEL;
            if (excludedEntityTypes != null && !excludedEntityTypes.isEmpty()
                    && excludedEntityTypes.contains(typeName)) {
                continue;
            }
            EntityNode node = new EntityNode(extracted.getName(), primaryEpisode.getGroupId());
            node.setLabels(labelsFor(typeName));
            node.setSummary("");
            node.setCreatedAt(DateTimeUtils.utcNow());
            nodes.add(node);

            List<Integer> indices = new ArrayList<>();
            if (extracted.getEpisodeIndices() != null) {
                for (Integer i : extracted.getEpisodeIndices()) {
                    if (i != null && i >= 0 && i < episodes.size()) {
                        indices.add(i);
                    }
                }
            }
            if (indices.isEmpty()) {
                for (int i = 0; i < episodes.size(); i++) {
                    indices.add(i);
                }
            }
            indexMap.put(node.getUuid(), indices);
        }
        return nodes;
    }

    static List<String> labelsFor(String typeName) {
        return DedupHelpers.ENTITY_BASE_LABEL.equals(typeName)
                ? Collections.singletonList(DedupHelpers.ENTITY_BASE_LABEL)
                : Arrays.asList(DedupHelpers.ENTITY_BASE_LABEL, typeName);
    }

    /**
     * Collapses extracted nodes with the same normalised name, keeping the one with more specific labels (or, on a
     * tie, the longer name) and merging episode indexes into it (upstream
     * {@code _collapse_exact_duplicate_extracted_nodes}).
     *
     * @param nodeEpisodeIndexMap updated in place; may be {@code null}
     */
    public static List<EntityNode> collapseExactDuplicateExtractedNodes(List<EntityNode> extractedNodes,
            Map<String, List<Integer>> nodeEpisodeIndexMap) {
        if (extractedNodes.size() < 2) {
            return extractedNodes;
        }
        Map<String, EntityNode> canonicalByName = new LinkedHashMap<>();
        for (EntityNode node : extractedNodes) {
            String normalized = DedupHelpers.normalizeStringExact(node.getName());
            EntityNode existing = canonicalByName.get(normalized);
            if (existing == null) {
                canonicalByName.put(normalized, node);
                continue;
            }
            int existingSpecific = new HashSet<>(specific(existing.getLabels())).size();
            int nodeSpecific = new HashSet<>(specific(node.getLabels())).size();
            if (nodeSpecific > existingSpecific || (nodeSpecific == existingSpecific
                    && PythonText.codePointLength(PythonText.strip(node.getName()))
                            > PythonText.codePointLength(PythonText.strip(existing.getName())))) {
                canonicalByName.put(normalized, node);
                if (nodeEpisodeIndexMap != null) {
                    List<Integer> oldIndices = pop(nodeEpisodeIndexMap, existing.getUuid());
                    List<Integer> newIndices = nodeEpisodeIndexMap.getOrDefault(node.getUuid(),
                            Collections.emptyList());
                    nodeEpisodeIndexMap.put(node.getUuid(), sortedUnion(newIndices, oldIndices));
                }
            } else if (nodeEpisodeIndexMap != null) {
                List<Integer> discarded = pop(nodeEpisodeIndexMap, node.getUuid());
                List<Integer> canonical = nodeEpisodeIndexMap.getOrDefault(existing.getUuid(),
                        Collections.emptyList());
                nodeEpisodeIndexMap.put(existing.getUuid(), sortedUnion(canonical, discarded));
            }
        }
        return new ArrayList<>(canonicalByName.values());
    }

    private static List<String> specific(List<String> labels) {
        List<String> result = new ArrayList<>();
        for (String l : labels) {
            if (!DedupHelpers.ENTITY_BASE_LABEL.equals(l)) {
                result.add(l);
            }
        }
        return result;
    }

    private static List<Integer> pop(Map<String, List<Integer>> map, String key) {
        List<Integer> value = map.remove(key);
        return value == null ? Collections.emptyList() : value;
    }

    static List<Integer> sortedUnion(List<Integer> a, List<Integer> b) {
        TreeSet<Integer> set = new TreeSet<>(a);
        set.addAll(b);
        return new ArrayList<>(set);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Resolution
    // ------------------------------------------------------------------------------------------------------------

    /**
     * {@link #resolveExtractedNodes(GraphitiClients, List, EpisodicNode, List, Map, List, Map, CancellationToken)}
     * without custom types, overrides or identity properties.
     */
    public static ResolvedNodes resolveExtractedNodes(GraphitiClients clients, List<EntityNode> extractedNodes,
            EpisodicNode episode, List<EpisodicNode> previousEpisodes) {
        return resolveExtractedNodes(clients, extractedNodes, episode, previousEpisodes, null, null, null,
                CancellationToken.NONE);
    }

    /**
     * Resolves extracted entities against the graph (upstream {@code resolve_extracted_nodes}): collects candidates
     * per node (identity-property lookup, exact names, then embedding similarity, all within the node's group),
     * resolves what it can deterministically (identity properties, exact and fuzzy names), and sends the rest to the
     * {@code dedupe_nodes.nodes} prompt in one call.
     *
     * @param clients the services
     * @param extractedNodes the new entities
     * @param episode the current episode, for the LLM's context; may be {@code null}
     * @param previousEpisodes earlier episodes, for the LLM's context; may be {@code null}
     * @param entityTypes custom entity types, for type descriptions; may be {@code null}
     * @param existingNodesOverride extra candidates for every node (only those in the node's group are used); may be
     *     {@code null}
     * @param identityProperties per entity type, the attributes that identify an entity of that type; may be
     *     {@code null}
     * @param cancellationToken cancels the call
     * @return the resolved node for each extracted node, in order; extracted id to resolved id; and the (extracted,
     *     canonical) pairs that were merged
     */
    public static ResolvedNodes resolveExtractedNodes(GraphitiClients clients, List<EntityNode> extractedNodes,
            EpisodicNode episode, List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes,
            List<EntityNode> existingNodesOverride, Map<String, List<String>> identityProperties,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(extractedNodes, "extractedNodes");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        token.throwIfCancellationRequested();
        List<List<EntityNode>> candidatesByExtracted = collectCandidateNodes(clients, extractedNodes,
                existingNodesOverride, identityProperties, token);
        token.throwIfCancellationRequested();

        DedupResolutionState state = new DedupResolutionState(extractedNodes.size());
        for (int idx = 0; idx < extractedNodes.size(); idx++) {
            EntityNode node = extractedNodes.get(idx);
            List<EntityNode> candidates = candidatesByExtracted.get(idx);
            if (candidates.isEmpty()) {
                continue;
            }
            DedupCandidateIndexes indexes = DedupHelpers.buildCandidateIndexes(candidates);
            DedupResolutionState local = new DedupResolutionState(1);
            DedupHelpers.resolveWithIdentityProperties(Collections.singletonList(node), indexes, local,
                    identityProperties);
            if (local.getResolvedNodes().get(0) != null) {
                commitResolution(state, local, idx);
                continue;
            }
            DedupHelpers.resolveWithSimilarity(Collections.singletonList(node), indexes, local);
            if (local.getResolvedNodes().get(0) != null) {
                commitResolution(state, local, idx);
                continue;
            }
            state.getUnresolvedIndices().add(idx);
        }

        if (!state.getUnresolvedIndices().isEmpty()) {
            List<EntityNode> all = new ArrayList<>();
            for (int i : state.getUnresolvedIndices()) {
                all.addAll(candidatesByExtracted.get(i));
            }
            List<EntityNode> llmCandidates = mergeCandidateNodes(all, null);
            resolveWithLlm(clients, extractedNodes, DedupHelpers.buildCandidateIndexes(llmCandidates), state, episode,
                    previousEpisodes, entityTypes, token);
        }

        for (int idx = 0; idx < extractedNodes.size(); idx++) {
            if (state.getResolvedNodes().get(idx) == null) {
                EntityNode node = extractedNodes.get(idx);
                state.getResolvedNodes().set(idx, node);
                state.getUuidMap().put(node.getUuid(), node.getUuid());
            }
        }

        List<EntityNode> resolved = new ArrayList<>();
        for (EntityNode n : state.getResolvedNodes()) {
            if (n != null) {
                resolved.add(n);
            }
        }
        return new ResolvedNodes(resolved, new LinkedHashMap<>(state.getUuidMap()),
                new ArrayList<>(state.getDuplicatePairs()));
    }

    /**
     * Concatenates candidate lists, dropping repeated ids and keeping first occurrences in order (upstream
     * {@code _merge_candidate_nodes}).
     */
    static List<EntityNode> mergeCandidateNodes(List<EntityNode> candidateNodes,
            List<EntityNode> existingNodesOverride) {
        Set<String> seen = new HashSet<>();
        List<EntityNode> result = new ArrayList<>();
        for (EntityNode c : candidateNodes) {
            if (seen.add(c.getUuid())) {
                result.add(c);
            }
        }
        if (existingNodesOverride != null) {
            for (EntityNode c : existingNodesOverride) {
                if (seen.add(c.getUuid())) {
                    result.add(c);
                }
            }
        }
        return result;
    }

    /**
     * Candidates for each extracted node, in order: identity-property matches, exact-name matches, semantic matches,
     * then {@code existingNodesOverride} (upstream {@code _collect_candidate_nodes}). All are in the node's group:
     * unlike upstream, override candidates from a different group than the node are dropped, so entities never merge
     * across groups.
     */
    static List<List<EntityNode>> collectCandidateNodes(GraphitiClients clients, List<EntityNode> extractedNodes,
            List<EntityNode> existingNodesOverride, Map<String, List<String>> identityProperties,
            CancellationToken cancellationToken) {
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        List<List<EntityNode>> identityResults = collectIdentityPropertyCandidateNodes(clients, extractedNodes,
                identityProperties, token);
        token.throwIfCancellationRequested();
        List<List<EntityNode>> exactNameResults = collectExactNameCandidateNodes(clients, extractedNodes, token);
        token.throwIfCancellationRequested();
        List<List<EntityNode>> searchResults = semanticCandidateSearch(clients, extractedNodes, token);

        List<List<EntityNode>> result = new ArrayList<>(extractedNodes.size());
        for (int i = 0; i < extractedNodes.size(); i++) {
            String groupId = extractedNodes.get(i).getGroupId();
            List<EntityNode> overrides = null;
            if (existingNodesOverride != null) {
                overrides = new ArrayList<>();
                for (EntityNode n : existingNodesOverride) {
                    if (Objects.equals(n.getGroupId(), groupId)) {
                        overrides.add(n);
                    }
                }
            }
            List<EntityNode> all = new ArrayList<>(identityResults.get(i));
            all.addAll(exactNameResults.get(i));
            all.addAll(searchResults.get(i));
            result.add(mergeCandidateNodes(all, overrides));
        }
        return result;
    }

    private static List<List<EntityNode>> emptyLists(int count) {
        List<List<EntityNode>> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            result.add(new ArrayList<>());
        }
        return result;
    }

    /**
     * For each node with a complete identity key, the entities in its group with the same identity values, from
     * {@code EntityNodeOperations.getByAttributeValues} (upstream {@code _collect_identity_property_candidate_nodes}).
     * A driver without the lookup, or a failing lookup, yields no candidates.
     */
    static List<List<EntityNode>> collectIdentityPropertyCandidateNodes(GraphitiClients clients,
            List<EntityNode> extractedNodes, Map<String, List<String>> identityProperties,
            CancellationToken cancellationToken) {
        if (extractedNodes.isEmpty()) {
            return new ArrayList<>();
        }
        if (identityProperties == null || identityProperties.isEmpty()) {
            return emptyLists(extractedNodes.size());
        }
        List<Supplier<List<EntityNode>>> lookups = new ArrayList<>();
        for (EntityNode node : extractedNodes) {
            lookups.add(() -> {
                String identityType = DedupHelpers.identityTypeForNode(node, identityProperties);
                IdentityKey identityKey = DedupHelpers.identityKeyForNode(node, identityProperties);
                if (identityType == null || identityKey == null) {
                    return new ArrayList<>();
                }
                Map<String, Object> values = new LinkedHashMap<>();
                for (Map.Entry<String, Object> entry : identityKey.getValues()) {
                    values.put(entry.getKey(), entry.getValue());
                }
                try {
                    return new ArrayList<>(clients.getDriver().entityNodeOps().getByAttributeValues(
                            node.getGroupId(), values, Collections.singletonList(identityType),
                            NODE_DEDUP_CANDIDATE_LIMIT));
                } catch (UnsupportedOperationException e) {
                    return new ArrayList<>();
                } catch (CancellationException e) {
                    throw e;
                } catch (RuntimeException e) {
                    MaintenanceLog.identityLookupFailed(clients.getLogger(), e, node.getUuid(), node.getGroupId(),
                            identityType);
                    return new ArrayList<>();
                }
            });
        }
        return Concurrency.semaphoreGather(lookups, clients.getMaxCoroutines(), cancellationToken);
    }

    /**
     * For each node, the stored entities in its group with the same normalised name, from one
     * {@code EntityNodeOperations.getByNames} call (upstream {@code _collect_exact_name_candidate_nodes}). A failing
     * lookup yields no candidates.
     */
    static List<List<EntityNode>> collectExactNameCandidateNodes(GraphitiClients clients,
            List<EntityNode> extractedNodes, CancellationToken cancellationToken) {
        if (extractedNodes.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> names = new ArrayList<>();
        List<String> groupIds = new ArrayList<>();
        for (EntityNode n : extractedNodes) {
            if (!n.getName().isEmpty()) {
                names.add(n.getName());
            }
            if (n.getGroupId() != null && !n.getGroupId().isEmpty()) {
                groupIds.add(n.getGroupId());
            }
        }
        if (names.isEmpty() || groupIds.isEmpty()) {
            return emptyLists(extractedNodes.size());
        }

        List<EntityNode> candidateNodes;
        try {
            candidateNodes = clients.getDriver().entityNodeOps().getByNames(names, groupIds);
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            MaintenanceLog.exactNameLookupFailed(clients.getLogger(), e, extractedNodes.size(),
                    new LinkedHashSet<>(groupIds).size());
            return emptyLists(extractedNodes.size());
        }

        Map<List<String>, List<EntityNode>> byGroupAndName = new LinkedHashMap<>();
        for (EntityNode candidate : candidateNodes) {
            String nameKey = DedupHelpers.normalizeStringExact(candidate.getName());
            if (nameKey.isEmpty()) {
                continue;
            }
            byGroupAndName.computeIfAbsent(Arrays.asList(candidate.getGroupId(), nameKey), k -> new ArrayList<>())
                    .add(candidate);
        }
        List<List<EntityNode>> result = new ArrayList<>();
        for (EntityNode node : extractedNodes) {
            List<EntityNode> found = byGroupAndName.get(
                    Arrays.asList(node.getGroupId(), DedupHelpers.normalizeStringExact(node.getName())));
            result.add(found == null ? new ArrayList<>() : new ArrayList<>(found));
        }
        return result;
    }

    /**
     * For each node with a non-blank name, the entities in its group whose name embedding has cosine similarity of at
     * least {@link #NODE_DEDUP_COSINE_MIN_SCORE} with the name's, at most {@link #NODE_DEDUP_CANDIDATE_LIMIT}, without
     * reranking (upstream {@code _semantic_candidate_search}). Names are embedded in one batch, or one by one if the
     * embedder does not support batches.
     *
     * @throws IllegalStateException the embedder returned the wrong number of vectors (upstream raises
     *     {@code ValueError})
     */
    static List<List<EntityNode>> semanticCandidateSearch(GraphitiClients clients, List<EntityNode> extractedNodes,
            CancellationToken cancellationToken) {
        if (extractedNodes.isEmpty()) {
            return new ArrayList<>();
        }
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        List<Integer> queryIndices = new ArrayList<>();
        List<String> queries = new ArrayList<>();
        for (int i = 0; i < extractedNodes.size(); i++) {
            String query = extractedNodes.get(i).getName().replace('\n', ' ');
            if (!PythonText.strip(query).isEmpty()) {
                queryIndices.add(i);
                queries.add(query);
            }
        }
        if (queries.isEmpty()) {
            return emptyLists(extractedNodes.size());
        }

        EmbedderClient embedder = clients.getEmbedder();
        List<float[]> queryVectors;
        try {
            queryVectors = embedder.createBatch(queries, token);
        } catch (UnsupportedOperationException e) {
            List<Supplier<float[]>> single = new ArrayList<>();
            for (String q : queries) {
                single.add(() -> embedder.create(q, token));
            }
            queryVectors = Concurrency.semaphoreGather(single, clients.getMaxCoroutines(), token);
        }
        if (queryVectors.size() != queries.size()) {
            throw new IllegalStateException(
                    "embedder returned " + queryVectors.size() + " vectors for " + queries.size() + " queries");
        }

        token.throwIfCancellationRequested();
        List<Supplier<List<EntityNode>>> searches = new ArrayList<>();
        for (int k = 0; k < queryIndices.size(); k++) {
            EntityNode node = extractedNodes.get(queryIndices.get(k));
            float[] vector = queryVectors.get(k);
            searches.add(() -> clients.getDriver().searchOps().nodeSimilaritySearch(vector, SearchFilters.NONE,
                    Collections.singletonList(node.getGroupId()), NODE_DEDUP_CANDIDATE_LIMIT,
                    NODE_DEDUP_COSINE_MIN_SCORE));
        }
        List<List<EntityNode>> searchResults = Concurrency.semaphoreGather(searches, clients.getMaxCoroutines(),
                token);

        List<List<EntityNode>> results = emptyLists(extractedNodes.size());
        for (int k = 0; k < queryIndices.size(); k++) {
            results.set(queryIndices.get(k), new ArrayList<>(searchResults.get(k)));
        }
        return results;
    }

    private static void commitResolution(DedupResolutionState state, DedupResolutionState local, int index) {
        EntityNode resolved = local.getResolvedNodes().get(0);
        if (resolved != null) {
            state.getResolvedNodes().set(index, resolved);
        }
        state.getUuidMap().putAll(local.getUuidMap());
        state.getDuplicatePairs().addAll(local.getDuplicatePairs());
    }

    /**
     * Sends the unresolved nodes to the {@code dedupe_nodes.nodes} prompt so the LLM can pick a duplicate or none
     * (upstream {@code _resolve_with_llm}). Malformed or repeated answers are ignored, so the result stays
     * deterministic. Unlike upstream, a chosen candidate from a different group than the node is treated as no
     * duplicate, so entities never merge across groups.
     */
    public static void resolveWithLlm(GraphitiClients clients, List<EntityNode> extractedNodes,
            DedupCandidateIndexes indexes, DedupResolutionState state, EpisodicNode episode,
            List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes,
            CancellationToken cancellationToken) {
        if (state.getUnresolvedIndices().isEmpty()) {
            return;
        }
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        token.throwIfCancellationRequested();
        org.slf4j.Logger logger = clients.getLogger();

        List<Map<String, Object>> extractedNodesContext = new ArrayList<>();
        for (int i = 0; i < state.getUnresolvedIndices().size(); i++) {
            EntityNode node = extractedNodes.get(state.getUnresolvedIndices().get(i));
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", i);
            entry.put("name", node.getName());
            entry.put("entity_type", new ArrayList<>(node.getLabels()));
            entry.put("entity_type_description", getEntityTypeDescription(node.getLabels(), entityTypes));
            extractedNodesContext.add(entry);
        }

        List<Map<String, Object>> existingNodesContext = new ArrayList<>();
        List<EntityNode> existing = indexes.getExistingNodes();
        for (int i = 0; i < existing.size(); i++) {
            EntityNode candidate = existing.get(i);
            Map<String, Object> entry = new LinkedHashMap<>(candidate.getAttributes());
            entry.put("candidate_id", i);
            entry.put("name", candidate.getName());
            entry.put("entity_types", new ArrayList<>(candidate.getLabels()));
            entry.put("summary", candidate.getSummary().isEmpty() ? ""
                    : PythonText.sliceTo(candidate.getSummary(), 120));
            existingNodesContext.add(entry);
        }

        Map<String, Object> context = new LinkedHashMap<>();
        context.put("extracted_nodes", extractedNodesContext);
        context.put("existing_nodes", existingNodesContext);
        context.put("episode_content", episode == null ? "" : episode.getContent());
        context.put("previous_episodes", previousEpisodesContext(previousEpisodes));

        int clientMaxTokens = clients.getLlmClient().getMaxTokens();
        int maxTokens = Math.min(clientMaxTokens > 0 ? clientMaxTokens : DEDUPE_NODES_MAX_TOKENS,
                DEDUPE_NODES_MAX_TOKENS);
        NodeResolutions response = clients.completePromptAs(PromptNames.DEDUPE_NODES_NODES, context,
                NodeResolutions.class, null, null, maxTokens, false, token);
        List<NodeDuplicate> resolutions = response.getEntityResolutions() == null ? Collections.emptyList()
                : response.getEntityResolutions();

        int unresolvedCount = state.getUnresolvedIndices().size();
        Set<Integer> receivedIds = new LinkedHashSet<>();
        for (NodeDuplicate r : resolutions) {
            receivedIds.add(r.getId());
        }
        List<Integer> missingIds = new ArrayList<>();
        for (int i = 0; i < unresolvedCount; i++) {
            if (!receivedIds.contains(i)) {
                missingIds.add(i);
            }
        }
        TreeSet<Integer> extraIds = new TreeSet<>();
        for (int id : receivedIds) {
            if (id < 0 || id >= unresolvedCount) {
                extraIds.add(id);
            }
        }
        if (!missingIds.isEmpty()) {
            MaintenanceLog.missingResolutions(logger, PythonText.repr(missingIds));
        }
        if (!extraIds.isEmpty()) {
            MaintenanceLog.extraResolutions(logger, unresolvedCount - 1, PythonText.repr(new ArrayList<>(extraIds)),
                    PythonText.repr(new ArrayList<>(new TreeSet<>(receivedIds))));
        }

        Set<Integer> processed = new HashSet<>();
        for (NodeDuplicate resolution : resolutions) {
            int relativeId = resolution.getId();
            int duplicateCandidateId = resolution.getDuplicateCandidateId();
            if (relativeId < 0 || relativeId >= unresolvedCount) {
                MaintenanceLog.invalidDedupeId(logger, relativeId, unresolvedCount - 1, resolutions.size());
                continue;
            }
            if (!processed.add(relativeId)) {
                MaintenanceLog.duplicateDedupeId(logger, relativeId);
                continue;
            }
            int originalIndex = state.getUnresolvedIndices().get(relativeId);
            EntityNode extractedNode = extractedNodes.get(originalIndex);

            EntityNode resolvedNode;
            if (duplicateCandidateId < 0) {
                resolvedNode = extractedNode;
            } else if (duplicateCandidateId < existing.size()) {
                EntityNode candidate = existing.get(duplicateCandidateId);
                if (!Objects.equals(candidate.getGroupId(), extractedNode.getGroupId())) {
                    MaintenanceLog.crossGroupDuplicate(logger, duplicateCandidateId, extractedNode.getUuid());
                    resolvedNode = extractedNode;
                } else {
                    resolvedNode = DedupHelpers.promoteResolvedNode(extractedNode, candidate);
                }
            } else {
                MaintenanceLog.invalidDuplicateCandidateId(logger, duplicateCandidateId, extractedNode.getUuid());
                resolvedNode = extractedNode;
            }

            state.getResolvedNodes().set(originalIndex, resolvedNode);
            state.getUuidMap().put(extractedNode.getUuid(), resolvedNode.getUuid());
            if (!resolvedNode.getUuid().equals(extractedNode.getUuid())) {
                state.getDuplicatePairs().add(new NodePair(extractedNode, resolvedNode));
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Attributes and summaries
    // ------------------------------------------------------------------------------------------------------------

    /** Maps each node id to the edges that start or end at it (upstream {@code _build_edges_by_node}). */
    public static Map<String, List<EntityEdge>> buildEdgesByNode(List<EntityEdge> edges) {
        Map<String, List<EntityEdge>> byNode = new LinkedHashMap<>();
        if (edges != null) {
            for (EntityEdge edge : edges) {
                byNode.computeIfAbsent(edge.getSourceNodeUuid(), k -> new ArrayList<>()).add(edge);
                byNode.computeIfAbsent(edge.getTargetNodeUuid(), k -> new ArrayList<>()).add(edge);
            }
        }
        return byNode;
    }

    /**
     * Extracts custom-type attributes for nodes whose labels include a custom type with at least one attribute
     * (upstream {@code extract_attributes_only_from_nodes}). Nodes are changed in place and returned.
     *
     * @param clients the services
     * @param nodes the nodes
     * @param episodes the current episode(s), or {@code null}
     * @param previousEpisodes earlier episodes, for context; may be {@code null}
     * @param entityTypes custom entity types; may be {@code null}
     * @param cancellationToken cancels the call
     */
    public static List<EntityNode> extractAttributesOnlyFromNodes(GraphitiClients clients, List<EntityNode> nodes,
            List<EpisodicNode> episodes, List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(nodes, "nodes");
        if (nodes.isEmpty() || entityTypes == null || entityTypes.isEmpty()) {
            return nodes;
        }
        List<EntityNode> inputNodes = new ArrayList<>();
        List<Supplier<Map<String, Object>>> operations = new ArrayList<>();
        for (EntityNode node : nodes) {
            Class<?> entityType = entityTypeForNode(node, entityTypes);
            if (entityType == null || EntityTypesUtils.getFields(entityType).isEmpty()) {
                continue;
            }
            inputNodes.add(node);
            operations.add(() -> extractEntityAttributes(clients, node, episodes, previousEpisodes, entityType,
                    cancellationToken));
        }
        if (inputNodes.isEmpty()) {
            return nodes;
        }
        List<Map<String, Object>> results = Concurrency.semaphoreGather(operations, clients.getMaxCoroutines(),
                cancellationToken);
        for (int i = 0; i < inputNodes.size(); i++) {
            EntityNode node = inputNodes.get(i);
            node.getAttributes().clear();
            node.getAttributes().putAll(results.get(i));
        }
        return nodes;
    }

    /**
     * {@link #extractAttributesFromNodes(GraphitiClients, List, List, List, Map, NodeSummaryFilter, List, boolean,
     * boolean, boolean, CancellationToken)} with defaults for the switches.
     */
    public static List<EntityNode> extractAttributesFromNodes(GraphitiClients clients, List<EntityNode> nodes,
            List<EpisodicNode> episodes, List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes,
            NodeSummaryFilter shouldSummarizeNode, CancellationToken cancellationToken) {
        return extractAttributesFromNodes(clients, nodes, episodes, previousEpisodes, entityTypes, shouldSummarizeNode,
                null, false, false, false, cancellationToken);
    }

    /**
     * Extracts attributes (unless skipped), updates summaries and embeds names (upstream
     * {@code extract_attributes_from_nodes}). Nodes are changed in place and returned.
     *
     * @param clients the services
     * @param nodes the nodes
     * @param episodes the current episode(s), or {@code null}
     * @param previousEpisodes earlier episodes, for context; may be {@code null}
     * @param entityTypes custom entity types; may be {@code null}
     * @param shouldSummarizeNode decides which nodes get a summary update; {@code null} for all
     * @param edges facts whose text short summaries are extended with; may be {@code null}
     * @param skipFactAppending summarise every node from the episodes with the LLM instead of appending facts
     * @param includeTypeDescriptions give the summary prompt the custom types' descriptions
     * @param skipAttributeExtraction skip attribute extraction
     * @param cancellationToken cancels the call
     */
    public static List<EntityNode> extractAttributesFromNodes(GraphitiClients clients, List<EntityNode> nodes,
            List<EpisodicNode> episodes, List<EpisodicNode> previousEpisodes, Map<String, Class<?>> entityTypes,
            NodeSummaryFilter shouldSummarizeNode, List<EntityEdge> edges, boolean skipFactAppending,
            boolean includeTypeDescriptions, boolean skipAttributeExtraction, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(nodes, "nodes");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        token.throwIfCancellationRequested();
        Map<String, List<EntityEdge>> edgesByNode = buildEdgesByNode(edges);

        if (!skipAttributeExtraction) {
            extractAttributesOnlyFromNodes(clients, nodes, episodes, previousEpisodes, entityTypes, token);
        }

        token.throwIfCancellationRequested();
        extractEntitySummariesBatch(clients, nodes, episodes, previousEpisodes, shouldSummarizeNode, edgesByNode,
                skipFactAppending, includeTypeDescriptions ? entityTypes : null, clients.getMaxCoroutines(),
                MAX_NODES, token);

        token.throwIfCancellationRequested();
        createEntityNodeEmbeddings(clients.getEmbedder(), nodes, token);
        return nodes;
    }

    /**
     * Embeds the names of the nodes that have one, in one batch (upstream {@code create_entity_node_embeddings} in
     * {@code nodes.py}).
     *
     * @throws IllegalStateException the embedder returned the wrong number of vectors
     */
    public static void createEntityNodeEmbeddings(EmbedderClient embedder, List<EntityNode> nodes,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(embedder, "embedder");
        Objects.requireNonNull(nodes, "nodes");
        List<EntityNode> filtered = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (EntityNode n : nodes) {
            if (!n.getName().isEmpty()) {
                filtered.add(n);
                names.add(n.getName());
            }
        }
        if (filtered.isEmpty()) {
            return;
        }
        List<float[]> embeddings = embedder.createBatch(names, CancellationToken.orNone(cancellationToken));
        if (embeddings.size() != filtered.size()) {
            throw new IllegalStateException(
                    "embedder returned " + embeddings.size() + " vectors for " + filtered.size() + " nodes");
        }
        for (int i = 0; i < filtered.size(); i++) {
            filtered.get(i).setNameEmbedding(embeddings.get(i));
        }
    }

    private static Class<?> entityTypeForNode(EntityNode node, Map<String, Class<?>> entityTypes) {
        if (entityTypes == null) {
            return null;
        }
        for (String label : node.getLabels()) {
            if (entityTypes.containsKey(label)) {
                return entityTypes.get(label);
            }
        }
        return null;
    }

    /**
     * Runs {@code extract_nodes.extract_attributes} for one node with its type as the response model, caps over-long
     * strings and overlays the result on the node's prior attributes (upstream {@code _extract_entity_attributes}).
     * Returns the merged attributes; the node is not changed.
     *
     * @throws com.tekthar.graphiti.llm.JsonResponseException the merged attributes do not fit the type (upstream's
     *     Pydantic validation error)
     */
    static Map<String, Object> extractEntityAttributes(GraphitiClients clients, EntityNode node,
            List<EpisodicNode> episodes, List<EpisodicNode> previousEpisodes, Class<?> entityType,
            CancellationToken cancellationToken) {
        Map<String, Object> prior = new LinkedHashMap<>(node.getAttributes());
        if (entityType == null || EntityTypesUtils.getFields(entityType).isEmpty()) {
            // No applicable type means nothing to extract: keep the prior attributes.
            return prior;
        }

        Map<String, Object> nodeData = new LinkedHashMap<>();
        nodeData.put("name", node.getName());
        nodeData.put("entity_types", new ArrayList<>(node.getLabels()));
        nodeData.put("attributes", node.getAttributes());
        Map<String, Object> attributesContext = buildEpisodeContext(nodeData, episodes, previousEpisodes);

        JsonNode response = clients.completePrompt(PromptNames.EXTRACT_NODES_EXTRACT_ATTRIBUTES, attributesContext,
                entityType, ModelSize.SMALL, node.getGroupId(), null, true, cancellationToken);

        Map<String, Object> merged = AttributeUtils.applyCappedAttributes(AttributeUtils.fromJsonResponse(response),
                entityType, prior, AttributeUtils.MergeMode.OVERLAY, AttributeUtils.DEFAULT_ATTRIBUTE_MAX_LENGTH,
                PromptNames.EXTRACT_NODES_EXTRACT_ATTRIBUTES, node.getUuid(), node.getGroupId(), clients.getLogger())
                .getAttributes();

        // Shape validation only, as upstream: the instance is discarded so defaults don't overwrite prior values.
        validateAttributes(merged, entityType);
        return merged;
    }

    static void validateAttributes(Map<String, Object> attributes, Class<?> entityType) {
        JsonNode json = ResponseModelSchema.getMapper().valueToTree(attributes);
        ResponseModelSchema.readValue(json, entityType);
    }

    /**
     * Updates summaries in batched LLM calls (upstream {@code _extract_entity_summaries_batch}). Without
     * {@code skipFactAppending}, a node whose summary plus its edges' facts fits in twice
     * {@link TextUtils#MAX_SUMMARY_CHARS} just gets the facts appended; the rest go to
     * {@code extract_nodes.extract_summaries_batch} in flights of {@code flightSize}. With it, every node with an
     * episode or a summary goes to {@code extract_nodes.extract_entity_summaries_from_episodes}.
     *
     * @param clients the services
     * @param nodes the nodes, changed in place
     * @param episodes the current episode(s), or {@code null}
     * @param previousEpisodes earlier episodes, for context; may be {@code null}
     * @param shouldSummarizeNode decides which nodes are summarised; {@code null} for all
     * @param edgesByNode each node's facts, from {@link #buildEdgesByNode}
     * @param skipFactAppending route every node through the episode-based prompt
     * @param entityTypes custom types whose descriptions the prompt gets, or {@code null}
     * @param maxCoroutines concurrent flights; {@code null} for the default
     * @param flightSize nodes per LLM call; {@link #MAX_NODES} by default
     * @param cancellationToken cancels the call
     */
    public static void extractEntitySummariesBatch(GraphitiClients clients, List<EntityNode> nodes,
            List<EpisodicNode> episodes, List<EpisodicNode> previousEpisodes, NodeSummaryFilter shouldSummarizeNode,
            Map<String, List<EntityEdge>> edgesByNode, boolean skipFactAppending, Map<String, Class<?>> entityTypes,
            Integer maxCoroutines, int flightSize, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(edgesByNode, "edgesByNode");
        if (flightSize < 1) {
            throw new IllegalArgumentException("flightSize must be at least 1");
        }
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        List<EntityNode> nodesNeedingLlm = new ArrayList<>();

        for (EntityNode node : nodes) {
            token.throwIfCancellationRequested();
            if (shouldSummarizeNode != null && !shouldSummarizeNode.shouldSummarize(node)) {
                continue;
            }
            if (skipFactAppending) {
                if (episodes != null || !node.getSummary().isEmpty()) {
                    nodesNeedingLlm.add(node);
                }
                continue;
            }

            List<EntityEdge> nodeEdges = edgesByNode.getOrDefault(node.getUuid(), Collections.emptyList());
            String summaryWithEdges = node.getSummary();
            if (!nodeEdges.isEmpty()) {
                List<String> facts = new ArrayList<>();
                for (EntityEdge e : nodeEdges) {
                    if (!e.getFact().isEmpty()) {
                        facts.add(e.getFact());
                    }
                }
                summaryWithEdges = PythonText.strip(summaryWithEdges + "\n" + String.join("\n", facts));
            }

            if (!summaryWithEdges.isEmpty()
                    && PythonText.codePointLength(summaryWithEdges) <= TextUtils.MAX_SUMMARY_CHARS * 2) {
                node.setSummary(summaryWithEdges);
                continue;
            }
            if (summaryWithEdges.isEmpty() && episodes == null) {
                continue;
            }
            nodesNeedingLlm.add(node);
        }

        if (nodesNeedingLlm.isEmpty()) {
            return;
        }

        List<Runnable> flights = new ArrayList<>();
        for (int start = 0; start < nodesNeedingLlm.size(); start += flightSize) {
            List<EntityNode> flight = new ArrayList<>(
                    nodesNeedingLlm.subList(start, Math.min(nodesNeedingLlm.size(), start + flightSize)));
            flights.add(() -> processSummaryFlight(clients, flight, episodes, previousEpisodes, skipFactAppending,
                    entityTypes, token));
        }
        Concurrency.semaphoreGatherRun(flights, maxCoroutines, token);
    }

    /**
     * Summarises one flight of nodes with one LLM call and applies the summaries by case-insensitive name (upstream
     * {@code _process_summary_flight}).
     */
    private static void processSummaryFlight(GraphitiClients clients, List<EntityNode> nodes,
            List<EpisodicNode> episodes, List<EpisodicNode> previousEpisodes, boolean useEpisodePrompt,
            Map<String, Class<?>> entityTypes, CancellationToken cancellationToken) {
        Map<String, Object> entityTypeDescriptions = new LinkedHashMap<>();
        if (entityTypes != null) {
            for (Map.Entry<String, Class<?>> entry : entityTypes.entrySet()) {
                String description = EntityTypesUtils.getDescription(entry.getValue());
                if (description != null && !description.isEmpty()) {
                    entityTypeDescriptions.put(entry.getKey(), truncateTypeDescription(description));
                }
            }
        }

        List<Map<String, Object>> entitiesContext = new ArrayList<>();
        for (EntityNode node : nodes) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", node.getName());
            entry.put("summary", node.getSummary());
            entry.put("entity_types", new ArrayList<>(node.getLabels()));
            entry.put("attributes", node.getAttributes());
            entitiesContext.add(entry);
        }

        Map<String, Object> batchContext = new LinkedHashMap<>();
        batchContext.put("entities", entitiesContext);
        batchContext.put("episode_content", episodeContent(episodes));
        batchContext.put("previous_episodes", previousEpisodesContext(previousEpisodes));
        batchContext.put("entity_type_descriptions", entityTypeDescriptions);

        String groupId = nodes.isEmpty() ? null : nodes.get(0).getGroupId();
        String promptName = useEpisodePrompt ? PromptNames.EXTRACT_NODES_EXTRACT_ENTITY_SUMMARIES_FROM_EPISODES
                : PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH;

        SummarizedEntities response = clients.completePromptAs(promptName, batchContext, SummarizedEntities.class,
                ModelSize.SMALL, groupId, null, false, cancellationToken);

        Map<String, List<EntityNode>> nameToNodes = new LinkedHashMap<>();
        for (EntityNode node : nodes) {
            nameToNodes.computeIfAbsent(PythonText.lower(node.getName()), k -> new ArrayList<>()).add(node);
        }
        List<SummarizedEntity> summaries = response.getSummaries() == null ? Collections.emptyList()
                : response.getSummaries();
        for (SummarizedEntity summarized : summaries) {
            List<EntityNode> matching = nameToNodes.get(PythonText.lower(summarized.getName()));
            if (matching != null) {
                String truncated = TextUtils.truncateAtSentence(summarized.getSummary(), TextUtils.MAX_SUMMARY_CHARS);
                for (EntityNode node : matching) {
                    node.setSummary(truncated);
                }
            } else {
                MaintenanceLog.unknownSummaryEntity(clients.getLogger(), PythonText.sliceTo(summarized.getName(), 30));
            }
        }
    }

    /** The context of {@code extract_nodes.extract_attributes} (upstream {@code _build_episode_context}). */
    static Map<String, Object> buildEpisodeContext(Map<String, Object> nodeData, List<EpisodicNode> episodes,
            List<EpisodicNode> previousEpisodes) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("node", nodeData);
        context.put("episode_content", episodeContent(episodes));
        context.put("previous_episodes", previousEpisodesContext(previousEpisodes));
        return context;
    }

    private static String episodeContent(List<EpisodicNode> episodes) {
        return episodes == null || episodes.isEmpty() ? "" : TextUtils.concatenateEpisodes(episodes);
    }

    static List<Map<String, Object>> previousEpisodesContext(List<EpisodicNode> previousEpisodes) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (previousEpisodes != null) {
            for (EpisodicNode ep : previousEpisodes) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("content", ep.getContent());
                entry.put("timestamp", PythonText.isoFormat(ep.getValidAt()));
                result.add(entry);
            }
        }
        return result;
    }

    private static String lstrip(String text) {
        int start = 0;
        while (start < text.length() && PythonText.isSpace(text.charAt(start))) {
            start++;
        }
        return text.substring(start);
    }

    // Python's str.splitlines() for the line breaks a description realistically contains.
    private static List<String> pythonSplitLines(String text) {
        String normalized = text.replace("\r\n", "\n");
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '\n' || c == '\r' || c == '\u000b' || c == '\f' || c == '\u001c' || c == '\u001d'
                    || c == '\u001e' || c == '\u0085' || c == ' ' || c == ' ') {
                parts.add(normalized.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(normalized.substring(start));
        if (!parts.isEmpty() && parts.get(parts.size() - 1).isEmpty()) {
            parts.remove(parts.size() - 1);
        }
        return parts;
    }
}
