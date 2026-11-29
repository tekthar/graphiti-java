// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_combined_extraction.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.EdgeTestData.map;
import static com.tekthar.graphiti.maintenance.EdgeTestData.types;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.llm.MockLLMClient;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.prompts.PythonText;
import com.tekthar.graphiti.utils.DateTimeUtils;
import com.tekthar.graphiti.utils.TextUtils;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CombinedExtractionTest {
    private static final String EXTRACT = PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE;
    private static final String TIMESTAMPS = PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS_BATCH;
    private static final List<EpisodicNode> NO_EPISODES = Collections.emptyList();

    @JsonClassDescription("A named business or organization.")
    static final class Company {
    }

    @JsonClassDescription("A named commercial product.")
    static final class Product {
    }

    @JsonClassDescription("One product integrates with another product.")
    static final class IntegratesWith {
    }

    @JsonClassDescription("A person.")
    static final class Person {
    }

    @JsonClassDescription("One entity sold another entity.")
    static final class Sold {
    }

    private static EdgeTestData.Setup makeClients() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(TIMESTAMPS, "{\"timestamps\": [{\"valid_at\": null, \"invalid_at\": null}]}");
        return s;
    }

    private static EpisodicNode makeEpisode() {
        return makeEpisode("Acme Robotics announced the Atlas launch.", null);
    }

    private static EpisodicNode makeEpisode(String content) {
        return makeEpisode(content, null);
    }

    private static EpisodicNode makeEpisode(String content, OffsetDateTime validAt) {
        return new EpisodicNode("test_episode", "group", EpisodeType.TEXT, "test", content,
                validAt != null ? validAt : DateTimeUtils.utcNow());
    }

    private static String entity(String name) {
        return entity(name, 0);
    }

    private static String entity(String name, int typeId) {
        return "{\"name\": \"" + name + "\", \"entity_type_id\": " + typeId + "}";
    }

    private static String fact(String source, String target, String relation, String fact, int... episodeIndices) {
        String indices = episodeIndices.length == 0 ? "[0]" : Arrays.stream(episodeIndices)
                .mapToObj(Integer::toString).collect(Collectors.joining(", ", "[", "]"));
        return "{\"source_entity_name\": \"" + source + "\", \"target_entity_name\": \"" + target
                + "\", \"relation_type\": \"" + relation + "\", \"fact\": \"" + fact + "\", \"episode_indices\": "
                + indices + "}";
    }

    private static String response(List<String> entities, String... edges) {
        return "{\"extracted_entities\": [" + String.join(", ", entities) + "], \"edges\": ["
                + String.join(", ", edges) + "]}";
    }

    private static CombinedExtractionOperations.ExtractedNodesAndEdges run(GraphitiClients clients,
            EpisodicNode episode, Map<String, Class<?>> entityTypes, List<String> excluded,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, Map<String, Class<?>> edgeTypes, boolean strict,
            String instructions) {
        return CombinedExtractionOperations.extractNodesAndEdges(clients, episode, NO_EPISODES, entityTypes, excluded,
                edgeTypeMap, edgeTypes, strict, instructions, null, CancellationToken.NONE);
    }

    private static CombinedExtractionOperations.ExtractedNodesAndEdges run(GraphitiClients clients) {
        return run(clients, makeEpisode(), null, null, null, null, false, null);
    }

    private static List<String> sortedNames(List<EntityNode> nodes) {
        return nodes.stream().map(EntityNode::getName).sorted(PythonText.CODE_POINT_ORDER)
                .collect(Collectors.toList());
    }

    private static Map<String, String> nameToUuid(List<EntityNode> nodes) {
        Map<String, String> map = new HashMap<>();
        for (EntityNode n : nodes) {
            map.put(n.getName(), n.getUuid());
        }
        return map;
    }

    @Test
    void excludingTheDefaultEntityRemapsTheCustomTypeToZero() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("Acme Robotics"), entity("Atlas launch")),
                fact("Acme Robotics", "Atlas launch", "ANNOUNCED", "Acme Robotics announced the Atlas launch.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients, makeEpisode(),
                types("Company", Company.class), Collections.singletonList("Entity"), null, null, false, null);

        assertEquals(Arrays.asList("Acme Robotics", "Atlas launch"), sortedNames(result.getNodes()));
        for (EntityNode n : result.getNodes()) {
            List<String> labels = new ArrayList<>(n.getLabels());
            Collections.sort(labels);
            assertEquals(Arrays.asList("Company", "Entity"), labels);
        }
        assertEquals(1, result.getEdges().size());
        assertEquals(result.getNodes().size(), result.getNodeEpisodeIndexMap().size());
        for (List<Integer> indices : result.getNodeEpisodeIndexMap().values()) {
            assertEquals(Collections.singletonList(0), indices);
        }
        String prompt = s.llm.callsFor(EXTRACT).get(0).text();
        assertFalse(prompt.contains("'entity_type_name': 'Entity'"));
        assertTrue(prompt.contains("'entity_type_id': 0"));
        assertTrue(prompt.contains("'entity_type_name': 'Company'"));
    }

    @Test
    void strictEdgeTypesFilterDerivedRelations() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("Atlas Home Robot"), entity("Acme Smart Hub")),
                fact("Atlas Home Robot", "Acme Smart Hub", "INTEGRATES_WITH",
                        "Atlas Home Robot integrates with Acme Smart Hub."),
                fact("Atlas Home Robot", "Acme Smart Hub", "SOLD_WITH", "Atlas Home Robot is sold with Acme Smart Hub.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients, makeEpisode(),
                types("Product", Product.class), Collections.singletonList("Entity"),
                map("Product", "Product", "INTEGRATES_WITH"), types("INTEGRATES_WITH", IntegratesWith.class), true,
                null);

        assertEquals(Arrays.asList("Acme Smart Hub", "Atlas Home Robot"), sortedNames(result.getNodes()));
        assertEquals(Collections.singletonList("INTEGRATES_WITH"),
                result.getEdges().stream().map(EntityEdge::getName).collect(Collectors.toList()));
        String prompt = s.llm.callsFor(EXTRACT).get(0).text();
        assertTrue(prompt.contains("If a relationship does not match any FACT TYPE, skip it"));
        assertTrue(prompt.contains("derive a new relation_type"));
    }

    @Test
    void strictEdgeTypesWithoutEdgeTypesExtractNothing() {
        EdgeTestData.Setup s = makeClients();

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients, makeEpisode(), null, null, null,
                null, true, null);

        assertTrue(result.getNodes().isEmpty());
        assertTrue(result.getEdges().isEmpty());
        assertTrue(result.getNodeEpisodeIndexMap().isEmpty());
        assertTrue(s.llm.calls.isEmpty());
    }

    @Test
    void materializesAMissingTargetEndpoint() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Collections.singletonList(entity("AMI")),
                fact("AMI", "version 2.18.1", "PINNED_AT", "AMI is pinned at version 2.18.1.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients);

        assertEquals(Arrays.asList("AMI", "version 2.18.1"), sortedNames(result.getNodes()));
        assertEquals(1, result.getEdges().size());
        EntityEdge edge = result.getEdges().get(0);
        assertEquals("PINNED_AT", edge.getName());
        assertEquals("AMI is pinned at version 2.18.1.", edge.getFact());
        Map<String, String> uuids = nameToUuid(result.getNodes());
        assertEquals(uuids.get("AMI"), edge.getSourceNodeUuid());
        assertEquals(uuids.get("version 2.18.1"), edge.getTargetNodeUuid());
        assertNotEquals(edge.getSourceNodeUuid(), edge.getTargetNodeUuid());
        assertEquals(new java.util.HashSet<>(uuids.values()), result.getNodeEpisodeIndexMap().keySet());
    }

    @Test
    void materializesAMissingSourceEndpoint() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Collections.singletonList(entity("production cluster")),
                fact("version 6.8.6", "production cluster", "DEPLOYED_ON",
                        "version 6.8.6 is deployed on the production cluster.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients);

        assertEquals(Arrays.asList("production cluster", "version 6.8.6"), sortedNames(result.getNodes()));
        Map<String, String> uuids = nameToUuid(result.getNodes());
        EntityEdge edge = result.getEdges().get(0);
        assertEquals(uuids.get("version 6.8.6"), edge.getSourceNodeUuid());
        assertEquals(uuids.get("production cluster"), edge.getTargetNodeUuid());
    }

    @Test
    void keepsAnEdgeWhenBothEndpointsArePresent() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("AMI"), entity("version 2.18.1")),
                fact("AMI", "version 2.18.1", "PINNED_AT", "AMI is pinned at version 2.18.1.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients);

        assertEquals(2, result.getNodes().size());
        assertEquals(1, result.getEdges().size());
        for (EntityNode n : result.getNodes()) {
            assertEquals(Collections.singletonList("Entity"), n.getLabels());
        }
        String prompt = s.llm.callsFor(EXTRACT).get(0).text();
        assertTrue(prompt.contains("source_entity_name and target_entity_name must be names from extracted_entities"));
        assertTrue(prompt.contains("If an endpoint is a value such as a version, add it as an entity."));
    }

    @Test
    void resolvesADanglingEndpointCaseInsensitively() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("AMI"), entity("Version 2.18.1")),
                fact("ami", "version 2.18.1", "PINNED_AT", "AMI is pinned at version 2.18.1.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients);

        assertEquals(2, result.getNodes().size());
        EntityEdge edge = result.getEdges().get(0);
        Map<String, String> uuids = nameToUuid(result.getNodes());
        assertEquals(uuids.get("AMI"), edge.getSourceNodeUuid());
        assertEquals(uuids.get("Version 2.18.1"), edge.getTargetNodeUuid());
    }

    @Test
    void doesNotResurrectAnExcludedEntityEndpoint() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("Alice"), entity("secret value", 1)),
                fact("Alice", "secret value", "KNOWS", "Alice knows secret value.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients, makeEpisode(),
                types("Person", Person.class), Collections.singletonList("Entity"), null, null, false, null);

        assertFalse(result.getNodes().stream().anyMatch(n -> n.getName().equals("secret value")));
        assertTrue(result.getEdges().isEmpty());
    }

    @Test
    void dropsOrphanNodesAndEmptyFacts() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("Alice"), entity("Bob"), entity("Orphan"),
                entity("  ")), fact("Alice", "Bob", "KNOWS", "Alice knows Bob."),
                fact("Alice", "Orphan", "KNOWS", "   "), fact("", "Bob", "KNOWS", "Someone knows Bob.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients);

        assertEquals(Arrays.asList("Alice", "Bob"),
                result.getNodes().stream().map(EntityNode::getName).collect(Collectors.toList()));
        assertEquals(1, result.getEdges().size());
        assertEquals("Alice knows Bob.", result.getEdges().get(0).getFact());
    }

    @Test
    void aRefusedTimestampBatchIsNotSwallowed() {
        // The base LLMClient asks the gate; the usual fake overrides generateResponse and would not.
        MockLLMClient llm = new MockLLMClient();
        llm.enqueue(response(Arrays.asList(entity("Alice"), entity("Bob")),
                fact("Alice", "Bob", "KNOWS", "Alice knows Bob.")));
        GraphitiClients clients = makeClients().clients.toBuilder().llmClient(llm).build();
        GraphitiCallContext context = GraphitiCallContext.builder("add_episode_bulk")
                .modelCallGate((call, token) -> !TIMESTAMPS.equals(call.getPromptName())).build();

        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(context)) {
            assertThrows(ModelCallRefusedException.class, () -> run(clients));
        }
        assertEquals(1, llm.getCalls().size());
    }

    @Test
    void aNullBatchAnswerDoesNotRetry() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("Alice"), entity("Bob")),
                fact("Alice", "Bob", "KNOWS", "Alice knows Bob.")));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients);

        assertEquals(1, result.getEdges().size());
        assertNull(result.getEdges().get(0).getValidAt());
        assertEquals(2, s.llm.calls.size());
        assertEquals(TIMESTAMPS, s.llm.calls.get(1).promptName);
        assertEquals(ModelSize.SMALL, s.llm.calls.get(1).modelSize);
    }

    @Test
    void keepsAnEndBeforeItsStart() {
        EdgeTestData.Setup s = makeClients();
        String start = "2024-02-01T00:00:00+00:00";
        String endBeforeStart = "2024-01-01T00:00:00+00:00";
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("Alice"), entity("Bob")),
                fact("Alice", "Bob", "KNOWS", "Alice knows Bob.")));
        s.llm.respond(TIMESTAMPS, "{\"timestamps\": [{\"valid_at\": \"" + start + "\", \"invalid_at\": \""
                + endBeforeStart + "\"}]}");

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients);

        EntityEdge edge = result.getEdges().get(0);
        assertEquals(start, PythonText.isoFormat(edge.getValidAt()));
        assertEquals(endBeforeStart, PythonText.isoFormat(edge.getInvalidAt()));
    }

    @Test
    void rendersATimelineWithContextTurns() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Collections.singletonList(entity("Acme Robotics"))));
        EpisodicNode targetA = makeEpisode("user turn one");
        EpisodicNode contextB = makeEpisode("ignored assistant turn");
        EpisodicNode targetC = makeEpisode("user turn two");

        CombinedExtractionOperations.extractNodesAndEdges(s.clients, Arrays.asList(targetA, targetC), NO_EPISODES,
                null, null, null, null, false, null, Arrays.asList(targetA, contextB, targetC),
                CancellationToken.NONE);

        String prompt = s.llm.callsFor(EXTRACT).get(0).text();
        int episode0 = prompt.indexOf("[Episode 0]");
        int context = prompt.indexOf("[CONTEXT EPISODE] (timestamp:");
        int episode1 = prompt.indexOf("[Episode 1]");
        assertTrue(episode0 >= 0 && episode0 < context && context < episode1);
        assertTrue(prompt.contains("ignored assistant turn"));
        assertTrue(prompt.contains("[CONTEXT EPISODE] are not numbered episodes"));
        assertTrue(prompt.contains("PREVIOUS MESSAGES and [CONTEXT EPISODE] messages to resolve"));
        assertFalse(prompt.contains("CONTEXT EPISODES:"));
    }

    @Test
    void timelineIndicesAttributeToTargetsOnly() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("Acme Robotics"), entity("Atlas launch")),
                fact("Acme Robotics", "Atlas launch", "ANNOUNCED", "Acme Robotics announced the Atlas launch.", 1)));
        EpisodicNode targetA = makeEpisode("user turn one");
        EpisodicNode contextB = makeEpisode("ignored assistant turn");
        EpisodicNode targetC = makeEpisode("user turn two");

        CombinedExtractionOperations.ExtractedNodesAndEdges result = CombinedExtractionOperations.extractNodesAndEdges(
                s.clients, Arrays.asList(targetA, targetC), NO_EPISODES, null, null, null, null, false, null,
                Arrays.asList(targetA, contextB, targetC), CancellationToken.NONE);

        assertEquals(1, result.getEdges().size());
        EntityEdge edge = result.getEdges().get(0);
        assertEquals(Collections.singletonList(targetC.getUuid()), edge.getEpisodes());
        assertEquals(targetC.getValidAt(), edge.getReferenceTime());
        assertFalse(result.getNodeEpisodeIndexMap().isEmpty());
        for (List<Integer> indices : result.getNodeEpisodeIndexMap().values()) {
            assertEquals(Collections.singletonList(1), indices);
        }
    }

    @Test
    void rendersCustomInstructionsAfterFactTypes() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Collections.emptyList()));

        run(s.clients, makeEpisode(), types("Product", Product.class), null, map("Product", "Product", "SOLD"),
                types("SOLD", Sold.class), false, "Only extract products launched after 2020.");

        String prompt = s.llm.callsFor(EXTRACT).get(0).text();
        assertTrue(prompt.contains("<CUSTOM INSTRUCTIONS>"));
        assertTrue(prompt.contains("Only extract products launched after 2020."));
        assertTrue(prompt.contains("the CUSTOM INSTRUCTION wins"));
        assertTrue(prompt.indexOf("</FACT TYPES>") < prompt.indexOf("<CUSTOM INSTRUCTIONS>"));
        assertTrue(prompt.indexOf("<CUSTOM INSTRUCTIONS>") < prompt.indexOf("<PREVIOUS MESSAGES>"));
        assertTrue(prompt.contains("[\"Product\", \"Product\"]"));
        assertTrue(prompt.contains("One entity sold another entity."));
    }

    @Test
    void omitsTheCustomInstructionsBlockWhenEmpty() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Collections.emptyList()));

        run(s.clients);

        assertFalse(s.llm.callsFor(EXTRACT).get(0).text().contains("<CUSTOM INSTRUCTIONS>"));
        assertTrue(s.llm.callsFor(TIMESTAMPS).isEmpty());
    }

    @Test
    void datesFactsInGroups() {
        int factCount = CombinedExtractionOperations.TIMESTAMP_BATCH_SIZE + 5;
        EdgeTestData.Setup s = makeClients();
        List<String> entities = IntStream.range(0, factCount + 1).mapToObj(i -> entity("Entity " + i))
                .collect(Collectors.toList());
        String[] facts = IntStream.range(0, factCount)
                .mapToObj(i -> fact("Entity " + i, "Entity " + (i + 1), "LINKS_TO",
                        "Entity " + i + " links to Entity " + (i + 1) + "."))
                .toArray(String[]::new);
        s.llm.respond(EXTRACT, response(entities, facts));
        List<Integer> groupSizes = new ArrayList<>();
        s.llm.on(TIMESTAMPS, call -> {
            int size = 0;
            for (int i = 0; i < factCount; i++) {
                if (call.text().contains("Entity " + i + " links to Entity")) {
                    size++;
                }
            }
            // graphiti-net fails the first call, which is the first group's there; the groups run on threads here, so
            // fail the first call of the first (full) group.
            boolean first;
            synchronized (groupSizes) {
                first = size == CombinedExtractionOperations.TIMESTAMP_BATCH_SIZE
                        && !groupSizes.contains(CombinedExtractionOperations.TIMESTAMP_BATCH_SIZE);
                groupSizes.add(size);
            }
            if (first) {
                throw new IllegalStateException("batch timestamps failed");
            }
            String one = "{\"valid_at\": \"2024-01-01T00:00:00Z\", \"invalid_at\": null}";
            return "{\"timestamps\": [" + String.join(", ", Collections.nCopies(size, one)) + "]}";
        });

        CombinedExtractionOperations.ExtractedNodesAndEdges result = run(s.clients);

        assertEquals(factCount, result.getEdges().size());
        List<Integer> sortedSizes = new ArrayList<>(groupSizes);
        Collections.sort(sortedSizes);
        List<Integer> expected = new ArrayList<>(Arrays.asList(CombinedExtractionOperations.TIMESTAMP_BATCH_SIZE,
                CombinedExtractionOperations.TIMESTAMP_BATCH_SIZE, 5));
        Collections.sort(expected);
        assertEquals(expected, sortedSizes);
        for (EntityEdge e : result.getEdges()) {
            assertNotNull(e.getValidAt());
        }
    }

    @Test
    void previousEpisodesAndSeveralEpisodesRenderAsUpstream() {
        EdgeTestData.Setup s = makeClients();
        s.llm.respond(EXTRACT, response(Arrays.asList(entity("Alice"), entity("Bob")),
                fact("Alice", "Bob", "KNOWS", "Alice knows Bob.", 1, 0)));
        EpisodicNode previous = makeEpisode("Earlier message",
                OffsetDateTime.of(2025, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC));
        EpisodicNode first = makeEpisode("Alice met Bob.");
        EpisodicNode second = makeEpisode("Bob met Alice.", first.getValidAt().plusMinutes(5));

        CombinedExtractionOperations.ExtractedNodesAndEdges result = CombinedExtractionOperations.extractNodesAndEdges(
                s.clients, Arrays.asList(first, second), Collections.singletonList(previous), null, null, null, null,
                false, null, null, CancellationToken.NONE);

        String prompt = s.llm.callsFor(EXTRACT).get(0).text();
        assertTrue(prompt.contains(
                "[{\"content\": \"Earlier message\", \"timestamp\": \"2025-01-02T03:04:05+00:00\"}]"));
        assertTrue(prompt.contains(TextUtils.concatenateEpisodes(Arrays.asList(first, second))));
        EntityEdge edge = result.getEdges().get(0);
        assertEquals(Arrays.asList(second.getUuid(), first.getUuid()), edge.getEpisodes());
        assertEquals(second.getValidAt(), edge.getReferenceTime());
        for (List<Integer> indices : result.getNodeEpisodeIndexMap().values()) {
            assertEquals(Arrays.asList(0, 1), indices);
        }
        assertEquals("group", s.llm.callsFor(EXTRACT).get(0).groupId);
    }
}
