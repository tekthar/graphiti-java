// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_node_operations.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.TestHarness.entity;
import static com.tekthar.graphiti.maintenance.TestHarness.episode;
import static com.tekthar.graphiti.maintenance.TestHarness.named;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.maintenance.DedupHelpers.DedupResolutionState;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.Nullable;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.utils.TextUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NodeOperationsTest {
    private static final String NO_DUPLICATE =
            "{\"entity_resolutions\": [{\"id\": 0, \"name\": \"x\", \"duplicate_candidate_id\": -1}]}";
    private static final List<EpisodicNode> NONE = Collections.emptyList();

    private static List<String> uuids(List<EntityNode> nodes) {
        return nodes.stream().map(EntityNode::getUuid).collect(Collectors.toList());
    }

    private static List<EpisodicNode> one(EpisodicNode episode) {
        return Collections.singletonList(episode);
    }

    private static NodeOperations.ResolvedNodes resolve(TestHarness h, EntityNode... extracted) {
        return NodeOperations.resolveExtractedNodes(h.clients, Arrays.asList(extracted), episode(), NONE);
    }

    private static DedupResolutionState state(int count, int... unresolved) {
        DedupResolutionState state = new DedupResolutionState(count);
        for (int i : unresolved) {
            state.getUnresolvedIndices().add(i);
        }
        return state;
    }

    private static void resolveWithLlm(TestHarness h, EntityNode extracted, List<EntityNode> candidates,
            DedupResolutionState state) {
        NodeOperations.resolveWithLlm(h.clients, Collections.singletonList(extracted),
                DedupHelpers.buildCandidateIndexes(candidates), state, episode(), NONE, null, CancellationToken.NONE);
    }

    private static Map<String, List<EntityEdge>> empty() {
        return new LinkedHashMap<>();
    }

    @Test
    void semanticCandidateSearchSkipsBlankNames() {
        TestHarness h = new TestHarness();
        List<EntityNode> nodes = Arrays.asList(named("Alice"), named(""), named("Bob"));

        List<List<EntityNode>> result = NodeOperations.semanticCandidateSearch(h.clients, nodes,
                CancellationToken.NONE);

        assertEquals(3, result.size());
        assertTrue(result.get(1).isEmpty());
        assertEquals(Arrays.asList("Alice", "Bob"), h.embedder.inputs);
    }

    @Test
    void semanticCandidateSearchRaisesOnVectorCountMismatch() {
        TestHarness h = new TestHarness();
        h.embedder.batchOverride = inputs -> Collections.singletonList(new float[] {0.1f, 0.2f, 0.3f});

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> NodeOperations
                .semanticCandidateSearch(h.clients, Arrays.asList(named("Alice"), named("Bob")),
                        CancellationToken.NONE));
        assertTrue(e.getMessage().contains("vectors"));
    }

    @Test
    void semanticCandidateSearchFallsBackToSingleEmbeddings() {
        TestHarness h = new TestHarness();
        h.embedder.batchOverride = inputs -> {
            throw new UnsupportedOperationException();
        };
        EntityNode stored = named("Alice");
        h.store(stored);

        List<List<EntityNode>> result = NodeOperations.semanticCandidateSearch(h.clients,
                Collections.singletonList(named("Alice")), CancellationToken.NONE);

        assertEquals(Collections.singletonList(stored.getUuid()), uuids(result.get(0)));
    }

    @Test
    void resolveNodesExactMatchSkipsLlm() {
        TestHarness h = new TestHarness();
        EntityNode candidate = named("Joe Michaels");
        h.store(candidate);
        EntityNode extracted = named("Joe Michaels");

        NodeOperations.ResolvedNodes result = resolve(h, extracted);

        assertEquals(candidate.getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertEquals(candidate.getUuid(), result.getUuidMap().get(extracted.getUuid()));
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void resolveNodesExactMatchPromotesGenericCandidateType() {
        TestHarness h = new TestHarness();
        EntityNode candidate = named("Audrey");
        h.store(candidate);
        EntityNode extracted = entity("Audrey").labels("Entity", "Person").build();

        NodeOperations.ResolvedNodes result = resolve(h, extracted);

        assertEquals(candidate.getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertEquals(Arrays.asList("Entity", "Person"), result.getResolvedNodes().get(0).getLabels());
        assertEquals(candidate.getUuid(), result.getUuidMap().get(extracted.getUuid()));
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void resolveNodesIdentityPropertiesMatchBeforeLlm() {
        EntityNode candidate = entity("ACME").labels("Entity", "Company").attr("domain", "acme.example")
                .attr("size", "enterprise").build();
        AttributeLookupDriver driver = new AttributeLookupDriver(new InMemoryGraphDriver(),
                (g, a, l) -> Collections.singletonList(candidate));
        TestHarness h = new TestHarness(16384, driver);
        EntityNode extracted = entity("ACME Incorporated").labels("Entity", "Company").attr("domain", "acme.example")
                .attr("size", null).attr("region", "us-west").build();

        NodeOperations.ResolvedNodes result = NodeOperations.resolveExtractedNodes(h.clients,
                Collections.singletonList(extracted), episode(), NONE, null, null,
                Collections.singletonMap("Company", Collections.singletonList("domain")), CancellationToken.NONE);

        assertEquals(candidate.getUuid(), result.getResolvedNodes().get(0).getUuid());
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("domain", "acme.example");
        expected.put("size", "enterprise");
        expected.put("region", "us-west");
        assertEquals(expected, result.getResolvedNodes().get(0).getAttributes());
        assertEquals(candidate.getUuid(), result.getUuidMap().get(extracted.getUuid()));
        assertEquals(Collections.singletonList(new NodePair(extracted, candidate)), result.getDuplicatePairs());
        assertTrue(h.llm.calls.isEmpty());
        assertEquals(1, driver.lookups.size());
        AttributeLookup lookup = driver.lookups.get(0);
        assertEquals("group", lookup.groupId);
        assertEquals(Collections.singletonList("Company"), lookup.labels);
        assertEquals(NodeOperations.NODE_DEDUP_CANDIDATE_LIMIT, lookup.limit);
        assertEquals("acme.example", lookup.attributes.get("domain"));
    }

    @Test
    void identityLookupIsSkippedWhenDriverDoesNotSupportIt() {
        TestHarness h = new TestHarness();
        EntityNode extracted = entity("ACME").labels("Entity", "Company").attr("domain", "acme.example").build();

        List<List<EntityNode>> result = NodeOperations.collectIdentityPropertyCandidateNodes(h.clients,
                Collections.singletonList(extracted),
                Collections.singletonMap("Company", Collections.singletonList("domain")), CancellationToken.NONE);

        assertEquals(1, result.size());
        assertTrue(result.get(0).isEmpty());
    }

    @Test
    void resolveNodesLowEntropyUsesLlm() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES, NO_DUPLICATE);
        h.store(named("Joseph"));
        EntityNode extracted = named("Joe");

        NodeOperations.ResolvedNodes result = resolve(h, extracted);

        assertEquals(extracted.getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertEquals(extracted.getUuid(), result.getUuidMap().get(extracted.getUuid()));
        assertEquals(1, h.llm.calls.size());
    }

    @Test
    void resolveNodesShortNameExactMatchSkipsLlm() {
        TestHarness h = new TestHarness();
        EntityNode candidate = named("Java");
        h.store(candidate);

        NodeOperations.ResolvedNodes result = resolve(h, named("Java"));

        assertEquals(candidate.getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void resolveNodesFuzzyMatch() {
        TestHarness h = new TestHarness();
        EntityNode candidate = named("Joe-Michaels");
        h.store(candidate);

        NodeOperations.ResolvedNodes result = resolve(h, named("Joe Michaels"));

        assertEquals(candidate.getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void collectCandidateNodesPrependsExactNameCandidates() {
        TestHarness h = new TestHarness();
        h.embedder.vectors.put("Alice", new float[] {1f, 0f, 0f});
        h.embedder.vectors.put("Alice Smith", new float[] {1f, 0f, 0f});
        EntityNode exact = named("Alice");
        exact.setNameEmbedding(new float[] {0f, 1f, 0f}); // not similar: found only by name
        EntityNode semantic = named("Alice Smith");
        h.store(exact, semantic);

        List<List<EntityNode>> result = NodeOperations.collectCandidateNodes(h.clients,
                Collections.singletonList(named("Alice")), null, null, CancellationToken.NONE);

        assertEquals(1, result.size());
        assertEquals(Arrays.asList(exact.getUuid(), semantic.getUuid()), uuids(result.get(0)));
    }

    @Test
    void collectCandidateNodesDedupesAndMergesOverride() {
        TestHarness h = new TestHarness();
        EntityNode candidate = named("Alice");
        h.store(candidate);
        EntityNode overrideDuplicate = entity("Alice Alt").uuid(candidate.getUuid()).build();

        List<List<EntityNode>> result = NodeOperations.collectCandidateNodes(h.clients,
                Collections.singletonList(named("Alice")), Collections.singletonList(overrideDuplicate), null,
                CancellationToken.NONE);

        assertEquals(1, result.size());
        assertEquals(1, result.get(0).size());
        EntityNode only = result.get(0).get(0);
        assertEquals(candidate.getUuid(), only.getUuid());
        assertEquals("Alice", only.getName());
    }

    @Test
    void collectExactNameCandidateNodesScopesByGroup() {
        TestHarness h = new TestHarness();
        EntityNode a = entity("Alice").group("group-a").build();
        EntityNode b = entity("Alice").group("group-b").build();
        h.store(a, b);

        List<List<EntityNode>> result = NodeOperations.collectExactNameCandidateNodes(h.clients,
                Arrays.asList(entity("Alice").group("group-a").build(), entity("Alice").group("group-b").build()),
                CancellationToken.NONE);
        assertEquals(Collections.singletonList(a.getUuid()), uuids(result.get(0)));
        assertEquals(Collections.singletonList(b.getUuid()), uuids(result.get(1)));
    }

    @Test
    void resolveNodesExactNameLookupHandlesSemanticMiss() {
        TestHarness h = new TestHarness();
        EntityNode candidate = named("Audrey");
        candidate.setNameEmbedding(new float[] {0f, 1f, 0f});
        h.store(candidate);
        EntityNode extracted = entity("Audrey").labels("Entity", "Person").build();

        NodeOperations.ResolvedNodes result = resolve(h, extracted);

        assertEquals(candidate.getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertEquals(Arrays.asList("Entity", "Person"), result.getResolvedNodes().get(0).getLabels());
        assertEquals(candidate.getUuid(), result.getUuidMap().get(extracted.getUuid()));
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void resolveNodesSemanticMissKeepsNodeWithoutLlm() {
        TestHarness h = new TestHarness();
        EntityNode extracted = named("Completely New Thing");

        NodeOperations.ResolvedNodes result = resolve(h, extracted);

        assertEquals(extracted.getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertEquals(extracted.getUuid(), result.getUuidMap().get(extracted.getUuid()));
        assertTrue(result.getDuplicatePairs().isEmpty());
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void resolveNodesMultipleExactMatchesUseLlm() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES,
                "{\"entity_resolutions\": [{\"id\": 0, \"name\": \"Java\", \"duplicate_candidate_id\": 0}]}");
        EntityNode candidate1 = named("Java");
        EntityNode candidate2 = named("Java");
        h.store(candidate1, candidate2);
        EntityNode extracted = named("Java");

        NodeOperations.ResolvedNodes result = resolve(h, extracted);

        assertEquals(candidate1.getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertEquals(candidate1.getUuid(), result.getUuidMap().get(extracted.getUuid()));
        assertEquals(1, h.llm.calls.size());
    }

    @Test
    void resolveNodesBatchesUnresolvedNodesIntoOneLlmCall() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES, "{\"entity_resolutions\": ["
                + "{\"id\": 0, \"name\": \"Joe\", \"duplicate_candidate_id\": -1},"
                + "{\"id\": 1, \"name\": \"Java\", \"duplicate_candidate_id\": 1}]}");
        h.embedder.vectors.put("Joe", new float[] {1f, 0f, 0f});
        h.embedder.vectors.put("Joseph", new float[] {1f, 0f, 0f});
        h.embedder.vectors.put("Java", new float[] {0f, 1f, 0f});
        EntityNode joseph = named("Joseph");
        EntityNode java1 = named("Java");
        EntityNode java2 = named("Java");
        h.store(joseph, java1, java2);
        EntityNode[] extracted = {named("Joe"), named("Java")};

        NodeOperations.ResolvedNodes result = resolve(h, extracted);

        assertEquals(extracted[0].getUuid(), result.getResolvedNodes().get(0).getUuid());
        assertEquals(java1.getUuid(), result.getResolvedNodes().get(1).getUuid());
        assertEquals(extracted[0].getUuid(), result.getUuidMap().get(extracted[0].getUuid()));
        assertEquals(java1.getUuid(), result.getUuidMap().get(extracted[1].getUuid()));
        assertEquals(1, h.llm.calls.size());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }

    @Test
    void resolveWithLlmCandidateAttributesCannotOverwriteCandidateId() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES,
                "{\"entity_resolutions\": [{\"id\": 0, \"name\": \"Dizzy Gillespie\", \"duplicate_candidate_id\": 0}]}");
        EntityNode candidate = entity("Dizzy Gillespie").attr("candidate_id", 999L).attr("genre", "jazz").build();
        EntityNode extracted = named("Dizzy");
        DedupResolutionState state = state(1, 0);

        resolveWithLlm(h, extracted, Collections.singletonList(candidate), state);

        List<Map<String, Object>> existing = list(h.prompts.last(PromptNames.DEDUPE_NODES_NODES).get("existing_nodes"));
        assertEquals(0, existing.get(0).get("candidate_id"));
        assertEquals("jazz", existing.get(0).get("genre"));
        assertEquals(candidate.getUuid(), state.getResolvedNodes().get(0).getUuid());
    }

    @Test
    void resolveWithLlmUpdatesUnresolved() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES,
                "{\"entity_resolutions\": [{\"id\": 0, \"name\": \"Dizzy Gillespie\", \"duplicate_candidate_id\": 0}]}");
        EntityNode extracted = named("Dizzy");
        EntityNode candidate = named("Dizzy Gillespie");
        DedupResolutionState state = state(1, 0);

        resolveWithLlm(h, extracted, Collections.singletonList(candidate), state);

        assertEquals(candidate.getUuid(), state.getResolvedNodes().get(0).getUuid());
        assertEquals(candidate.getUuid(), state.getUuidMap().get(extracted.getUuid()));
        Map<String, Object> context = h.prompts.last(PromptNames.DEDUPE_NODES_NODES);
        assertEquals(0, list(context.get("existing_nodes")).get(0).get("candidate_id"));
        assertEquals("Default Entity Type",
                list(context.get("extracted_nodes")).get(0).get("entity_type_description"));
        assertEquals(Collections.singletonList(new NodePair(extracted, candidate)), state.getDuplicatePairs());
    }

    @ParameterizedTest
    @CsvSource({"32768,16384", "4096,4096", "0,16384"})
    void resolveWithLlmCapsCompletionBudget(int clientMaxTokens, int expected) {
        TestHarness h = new TestHarness(clientMaxTokens, null);
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES, NO_DUPLICATE);

        resolveWithLlm(h, named("Dizzy"), Collections.singletonList(named("Dizzy Gillespie")), state(1, 0));

        assertEquals(1, h.llm.calls.size());
        assertEquals(expected, h.llm.calls.get(0).maxTokens);
    }

    @Test
    void resolveWithLlmPromotesGenericCandidateType() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES,
                "{\"entity_resolutions\": [{\"id\": 0, \"name\": \"Audrey\", \"duplicate_candidate_id\": 0}]}");
        EntityNode extracted = entity("Audrey").labels("Entity", "Person").build();
        EntityNode candidate = named("Audrey");
        DedupResolutionState state = state(1, 0);

        resolveWithLlm(h, extracted, Collections.singletonList(candidate), state);

        assertSame(candidate, state.getResolvedNodes().get(0));
        assertEquals(Arrays.asList("Entity", "Person"), candidate.getLabels());
        assertEquals(Collections.singletonList(new NodePair(extracted, candidate)), state.getDuplicatePairs());
    }

    @Test
    void resolveWithLlmIgnoresOutOfRangeRelativeIds() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES,
                "{\"entity_resolutions\": [{\"id\": 5, \"name\": \"Dexter\", \"duplicate_candidate_id\": -1}]}");
        DedupResolutionState state = state(1, 0);

        resolveWithLlm(h, named("Dexter"), Collections.emptyList(), state);

        assertNull(state.getResolvedNodes().get(0));
        assertTrue(h.logger.any("WARN", "Skipping invalid LLM dedupe id 5"));
    }

    @Test
    void resolveWithLlmIgnoresDuplicateRelativeIds() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES, "{\"entity_resolutions\": ["
                + "{\"id\": 0, \"name\": \"Dizzy Gillespie\", \"duplicate_candidate_id\": 0},"
                + "{\"id\": 0, \"name\": \"Dizzy\", \"duplicate_candidate_id\": -1}]}");
        EntityNode extracted = named("Dizzy");
        EntityNode candidate = named("Dizzy Gillespie");
        DedupResolutionState state = state(1, 0);

        resolveWithLlm(h, extracted, Collections.singletonList(candidate), state);

        assertEquals(candidate.getUuid(), state.getResolvedNodes().get(0).getUuid());
        assertEquals(Collections.singletonList(new NodePair(extracted, candidate)), state.getDuplicatePairs());
    }

    @Test
    void resolveWithLlmInvalidCandidateIdDefaultsToExtracted() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.DEDUPE_NODES_NODES,
                "{\"entity_resolutions\": [{\"id\": 0, \"name\": \"Dexter\", \"duplicate_candidate_id\": 999}]}");
        EntityNode extracted = named("Dexter");
        DedupResolutionState state = state(1, 0);

        resolveWithLlm(h, extracted, Collections.emptyList(), state);

        assertSame(extracted, state.getResolvedNodes().get(0));
        assertEquals(extracted.getUuid(), state.getUuidMap().get(extracted.getUuid()));
        assertTrue(state.getDuplicatePairs().isEmpty());
    }

    private static void summaries(TestHarness h, List<EntityNode> nodes, List<EpisodicNode> episodes,
            NodeOperations.NodeSummaryFilter filter, Map<String, List<EntityEdge>> edgesByNode) {
        NodeOperations.extractEntitySummariesBatch(h.clients, nodes, episodes, NONE, filter, edgesByNode, false, null,
                null, NodeOperations.MAX_NODES, CancellationToken.NONE);
    }

    @Test
    void batchSummariesShortSummaryNoLlm() {
        TestHarness h = new TestHarness();
        EntityNode node = entity("Test Node").summary("Old summary").build();

        summaries(h, Collections.singletonList(node), one(episode()), null, empty());

        assertEquals("Old summary", node.getSummary());
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void batchSummariesCallbackSkipSummary() {
        TestHarness h = new TestHarness();
        EntityNode node = entity("Test Node").summary("Old summary").build();

        summaries(h, Collections.singletonList(node), one(episode()), n -> false, empty());

        assertEquals("Old summary", node.getSummary());
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void batchSummariesSelectiveCallback() {
        TestHarness h = new TestHarness();
        EntityNode user = entity("User").labels("Entity", "User").summary("Old").build();
        EntityNode topic = entity("Topic").labels("Entity", "Topic").summary("Old").build();

        summaries(h, Arrays.asList(user, topic), one(episode()), n -> !n.getLabels().contains("User"), empty());

        assertEquals("Old", user.getSummary());
        assertEquals("Old", topic.getSummary());
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void extractAttributesFromNodesWithCallback() {
        TestHarness h = new TestHarness();
        EntityNode node1 = entity("Node1").labels("Entity", "User").summary("Old1").build();
        EntityNode node2 = entity("Node2").labels("Entity", "Topic").summary("Old2").build();
        List<String> tracker = new ArrayList<>();

        List<EntityNode> results = NodeOperations.extractAttributesFromNodes(h.clients, Arrays.asList(node1, node2),
                one(episode()), NONE, null, n -> {
                    tracker.add(n.getName());
                    return !n.getLabels().contains("User");
                }, CancellationToken.NONE);

        assertEquals(Arrays.asList("Node1", "Node2"), tracker);
        assertEquals("Old1", results.get(0).getSummary());
        assertEquals("Old2", results.get(1).getSummary());
        for (EntityNode n : results) {
            assertNotNull(n.getNameEmbedding());
        }
    }

    @JsonClassDescription("A patient.")
    static final class Patient {
        @Nullable
        String firstName;

        @Nullable
        String lastName;

        @Nullable
        String favoriteColor;
    }

    @Test
    void extractAttributesFromNodesKeepsInitialNullsFromResponse() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_ATTRIBUTES,
                "{\"first_name\": \"John\", \"last_name\": null, \"favorite_color\": null}");
        EntityNode node = entity("John Smith").labels("Entity", "Patient").summary("Existing summary")
                .attr("last_name", "Smith").build();

        List<EntityNode> results = NodeOperations.extractAttributesFromNodes(h.clients,
                Collections.singletonList(node), one(episode()), NONE,
                Collections.singletonMap("Patient", Patient.class), n -> false, CancellationToken.NONE);

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("first_name", "John");
        expected.put("last_name", "Smith");
        expected.put("favorite_color", null);
        assertEquals(expected, results.get(0).getAttributes());
        assertEquals(1, h.llm.calls.size());
        LlmCall call = h.llm.calls.get(0);
        assertEquals(Patient.class, call.responseModel);
        assertEquals(ModelSize.SMALL, call.modelSize);
        assertTrue(call.attributeExtraction);
        assertEquals("group", call.groupId);
        @SuppressWarnings("unchecked")
        Map<String, Object> nodeData = (Map<String, Object>) h.prompts
                .last(PromptNames.EXTRACT_NODES_EXTRACT_ATTRIBUTES).get("node");
        assertEquals(Arrays.asList("name", "entity_types", "attributes"), new ArrayList<>(nodeData.keySet()));
    }

    @Test
    void batchSummariesCallsLlmForLongSummary() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH,
                "{\"summaries\": [{\"name\": \"Test Node\", \"summary\": \"Condensed summary\"}]}");
        EntityNode node = entity("Test Node").summary("Short").build();
        EntityEdge edge = TestHarness.edge(node.getUuid(), "other-uuid", "x".repeat(TextUtils.MAX_SUMMARY_CHARS * 2));
        Map<String, List<EntityEdge>> edgesByNode = new LinkedHashMap<>();
        edgesByNode.put(node.getUuid(), Arrays.asList(edge, edge));

        summaries(h, Collections.singletonList(node), one(episode()), null, edgesByNode);

        assertEquals(1, h.llm.calls.size());
        assertEquals("Condensed summary", node.getSummary());
    }

    @Test
    void extractAttributesPreservesPriorAttributesWhenEntityTypesNone() {
        TestHarness h = new TestHarness();
        EntityNode node = entity("Alice").labels("Entity", "Person").summary("Existing summary").attr("age", 30L)
                .attr("city", "New York").build();

        List<EntityNode> results = NodeOperations.extractAttributesFromNodes(h.clients,
                Collections.singletonList(node), one(episode()), NONE, null, null, CancellationToken.NONE);

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("age", 30L);
        expected.put("city", "New York");
        assertEquals(expected, results.get(0).getAttributes());
    }

    static final class Organization {
        @Nullable
        String industry;
    }

    @Test
    void extractAttributesPreservesPriorAttributesWhenLabelNotInEntityTypes() {
        TestHarness h = new TestHarness();
        EntityNode node = entity("Alice").labels("Entity", "Person").summary("Existing summary").attr("age", 30L)
                .attr("city", "New York").build();

        List<EntityNode> results = NodeOperations.extractAttributesFromNodes(h.clients,
                Collections.singletonList(node), one(episode()), NONE,
                Collections.singletonMap("Organization", Organization.class), null, CancellationToken.NONE);

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("age", 30L);
        expected.put("city", "New York");
        assertEquals(expected, results.get(0).getAttributes());
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void extractAttributesCapsOverLongValuesAndKeepsPrior() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_ATTRIBUTES,
                "{\"industry\": \"" + "x".repeat(AttributeUtils.DEFAULT_ATTRIBUTE_MAX_LENGTH + 1) + "\"}");
        EntityNode node = entity("Acme").labels("Entity", "Organization").attr("industry", "Software").build();

        NodeOperations.extractAttributesOnlyFromNodes(h.clients, Collections.singletonList(node), one(episode()),
                NONE, Collections.singletonMap("Organization", Organization.class), CancellationToken.NONE);

        assertEquals("Software", node.getAttributes().get("industry"));
    }

    @Test
    void resolveExtractedNodesHonoursCancellation() {
        TestHarness h = new TestHarness();
        CancellationToken token = new CancellationToken();
        token.cancel();

        assertThrows(CancellationException.class, () -> NodeOperations.resolveExtractedNodes(h.clients,
                Collections.singletonList(named("Alice")), null, null, null, null, null, token));
        assertThrows(CancellationException.class, () -> NodeOperations.extractAttributesFromNodes(h.clients,
                Collections.singletonList(named("Alice")), null, null, null, null, token));
    }
}
