// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_entity_extraction.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.TestHarness.entity;
import static com.tekthar.graphiti.maintenance.TestHarness.episode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.ExtractedEntities;
import com.tekthar.graphiti.prompts.PromptNames;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class EntityExtractionTest {
    @JsonClassDescription("A human person.")
    static final class Person {
    }

    @JsonClassDescription("A user of the system.")
    static final class User {
    }

    @JsonClassDescription("A named business or organization.")
    static final class Company {
    }

    @JsonClassDescription("A business or organization.")
    static final class Organization {
    }

    private static final List<EpisodicNode> NONE = Collections.emptyList();

    private static String promptFor(EpisodeType source) {
        switch (source) {
            case MESSAGE:
                return PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE;
            case JSON:
                return PromptNames.EXTRACT_NODES_EXTRACT_JSON;
            default:
                return PromptNames.EXTRACT_NODES_EXTRACT_TEXT;
        }
    }

    private static TestHarness withExtraction(String json, EpisodeType source) {
        TestHarness h = new TestHarness();
        h.llm.respond(promptFor(source), json);
        return h;
    }

    private static TestHarness withExtraction(String json) {
        return withExtraction(json, EpisodeType.TEXT);
    }

    private static NodeOperations.ExtractedNodes extract(TestHarness h, EpisodicNode episode,
            Map<String, Class<?>> entityTypes, List<String> excluded) {
        return NodeOperations.extractNodes(h.clients, episode, NONE, entityTypes, excluded, null,
                CancellationToken.NONE);
    }

    private static List<String> names(List<EntityNode> nodes) {
        return nodes.stream().map(EntityNode::getName).collect(Collectors.toList());
    }

    private static EntityNode byName(List<EntityNode> nodes, String name) {
        return nodes.stream().filter(n -> n.getName().equals(name)).findFirst().orElseThrow(AssertionError::new);
    }

    @Test
    void smallInputSingleLlmCall() {
        TestHarness h = withExtraction("{\"extracted_entities\": [{\"name\": \"Alice\", \"entity_type_id\": 0}, "
                + "{\"name\": \"Bob\", \"entity_type_id\": 0}]}");

        NodeOperations.ExtractedNodes result = extract(h, episode("Alice talked to Bob.", EpisodeType.TEXT), null,
                null);

        assertEquals(Arrays.asList("Alice", "Bob"), names(result.getNodes()));
        assertEquals(1, h.llm.calls.size());
    }

    @Test
    void extractsEntityTypes() {
        TestHarness h = withExtraction("{\"extracted_entities\": [{\"name\": \"Alice\", \"entity_type_id\": 1}, "
                + "{\"name\": \"Acme Corp\", \"entity_type_id\": 0}]}");

        NodeOperations.ExtractedNodes result = extract(h, episode("Alice works at Acme Corp.", EpisodeType.TEXT),
                Collections.singletonMap("Person", Person.class), null);

        assertTrue(byName(result.getNodes(), "Alice").getLabels().contains("Person"));
        assertEquals(Collections.singletonList("Entity"), byName(result.getNodes(), "Acme Corp").getLabels());
    }

    @Test
    void excludesEntityTypes() {
        TestHarness h = withExtraction("{\"extracted_entities\": [{\"name\": \"Project X\", \"entity_type_id\": 0}]}");

        NodeOperations.ExtractedNodes result = extract(h, episode("Alice created Project X.", EpisodeType.TEXT),
                Collections.singletonMap("User", User.class), Collections.singletonList("User"));

        assertEquals(1, result.getNodes().size());
        assertEquals("Project X", result.getNodes().get(0).getName());
        assertEquals(1, h.llm.calls.size());
        assertFalse(h.llm.calls.get(0).text().contains("'entity_type_name': 'User'"));
    }

    @Test
    void excludingDefaultEntityRemapsCustomTypeToZero() {
        TestHarness h = withExtraction(
                "{\"extracted_entities\": [{\"name\": \"Acme Robotics\", \"entity_type_id\": 0}]}");

        NodeOperations.ExtractedNodes result = extract(h,
                episode("Acme Robotics announced the Atlas launch.", EpisodeType.TEXT),
                Collections.singletonMap("Company", Company.class), Collections.singletonList("Entity"));

        assertEquals(1, result.getNodes().size());
        EntityNode node = result.getNodes().get(0);
        assertEquals("Acme Robotics", node.getName());
        assertEquals(Arrays.asList("Entity", "Company"), node.getLabels());
        String text = h.llm.calls.get(0).text();
        assertFalse(text.contains("'entity_type_name': 'Entity'"));
        assertTrue(text.contains("'entity_type_id': 0"));
        assertTrue(text.contains("'entity_type_name': 'Company'"));
    }

    @Test
    void excludingAllEntityTypesSkipsLlm() {
        TestHarness h = new TestHarness();

        NodeOperations.ExtractedNodes result = extract(h,
                episode("Acme Robotics announced the Atlas launch.", EpisodeType.TEXT), null,
                Collections.singletonList("Entity"));

        assertTrue(result.getNodes().isEmpty());
        assertTrue(result.getNodeEpisodeIndexMap().isEmpty());
        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void filtersEmptyNames() {
        TestHarness h = withExtraction("{\"extracted_entities\": [{\"name\": \"Alice\", \"entity_type_id\": 0}, "
                + "{\"name\": \"\", \"entity_type_id\": 0}, {\"name\": \"   \", \"entity_type_id\": 0}]}");

        NodeOperations.ExtractedNodes result = extract(h, episode("Alice is here.", EpisodeType.TEXT), null, null);

        assertEquals(Collections.singletonList("Alice"), names(result.getNodes()));
    }

    @Test
    void collapsesExactDuplicateNamesPreferringSpecificType() {
        TestHarness h = withExtraction("{\"extracted_entities\": [{\"name\": \"Caroline\", \"entity_type_id\": 0}, "
                + "{\"name\": \"Caroline\", \"entity_type_id\": 1}, {\"name\": \"Melanie\", \"entity_type_id\": 1}]}",
                EpisodeType.MESSAGE);

        NodeOperations.ExtractedNodes result = extract(h, episode(
                "Caroline: Hey Mel! Good to see you! How have you been?\nMelanie: Hey Caroline! Good to see you!",
                EpisodeType.MESSAGE), Collections.singletonMap("Person", Person.class), null);

        List<EntityNode> nodes = result.getNodes();
        assertEquals(Arrays.asList("Caroline", "Melanie"), names(nodes));
        assertTrue(nodes.get(0).getLabels().contains("Person"));
        assertEquals(2, result.getNodeEpisodeIndexMap().size());
        assertEquals(Collections.singletonList(0), result.getNodeEpisodeIndexMap().get(nodes.get(0).getUuid()));
    }

    @Test
    void multiEpisodeExtractionMapsEpisodeIndicesAndAddsAttribution() {
        TestHarness h = withExtraction("{\"extracted_entities\": ["
                + "{\"name\": \"Alice\", \"entity_type_id\": 0, \"episode_indices\": [0, 2, 7]},"
                + "{\"name\": \"Bob\", \"entity_type_id\": 0, \"episode_indices\": []}]}", EpisodeType.MESSAGE);
        OffsetDateTime t = OffsetDateTime.of(2025, 1, 1, 10, 0, 0, 0, ZoneOffset.UTC);
        List<EpisodicNode> episodes = Arrays.asList(
                episode("a", EpisodeType.MESSAGE, "group", t),
                episode("b", EpisodeType.MESSAGE, "group", t.plusMinutes(1)),
                episode("c", EpisodeType.MESSAGE, "group", t.plusMinutes(2)));

        NodeOperations.ExtractedNodes result = NodeOperations.extractNodes(h.clients, episodes, NONE, null, null,
                "Be careful.", CancellationToken.NONE);

        List<EntityNode> nodes = result.getNodes();
        assertEquals(Arrays.asList(0, 2), result.getNodeEpisodeIndexMap().get(nodes.get(0).getUuid()));
        assertEquals(Arrays.asList(0, 1, 2), result.getNodeEpisodeIndexMap().get(nodes.get(1).getUuid()));
        Map<String, Object> context = h.prompts.last(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE);
        assertTrue(((String) context.get("custom_extraction_instructions"))
                .startsWith("Be careful.\n7. **Episode Attribution**"));
        assertEquals("2025-01-01T10:00:00+00:00", context.get("episode_timestamp"));
        assertTrue(((String) context.get("episode_content"))
                .contains("[Episode 2] (timestamp: 2025-01-01T10:02:00+00:00)\nc"));
        assertEquals(Arrays.asList("episode_content", "episode_timestamp", "previous_episodes",
                "custom_extraction_instructions", "entity_types", "source_description"),
                new ArrayList<>(context.keySet()));
    }

    @ParameterizedTest
    @CsvSource({"TEXT,extract_nodes.extract_text", "JSON,extract_nodes.extract_json",
        "MESSAGE,extract_nodes.extract_message"})
    void usesPromptForEpisodeType(EpisodeType source, String promptName) {
        TestHarness h = withExtraction("{\"extracted_entities\": []}", source);

        extract(h, episode(source == EpisodeType.JSON ? "{}" : "x", source), null, null);

        assertEquals(1, h.llm.calls.size());
        LlmCall call = h.llm.calls.get(0);
        assertEquals(promptName, call.promptName);
        assertEquals(ExtractedEntities.class, call.responseModel);
        assertEquals("group", call.groupId);
    }

    @Test
    void defaultEntityTypeAlwaysIncluded() {
        List<Map<String, Object>> context = NodeOperations.buildEntityTypesContext(null);

        assertEquals(1, context.size());
        assertEquals(0, context.get(0).get("entity_type_id"));
        assertEquals("Entity", context.get(0).get("entity_type_name"));
    }

    private static Map<String, Class<?>> personAndOrganization() {
        Map<String, Class<?>> types = new LinkedHashMap<>();
        types.put("Person", Person.class);
        types.put("Organization", Organization.class);
        return types;
    }

    @Test
    void customTypesAddedAfterDefault() {
        List<Map<String, Object>> context = NodeOperations.buildEntityTypesContext(personAndOrganization());

        assertEquals(3, context.size());
        assertEquals("Entity", context.get(0).get("entity_type_name"));
        assertEquals("Person", context.get(1).get("entity_type_name"));
        assertEquals(1, context.get(1).get("entity_type_id"));
        assertEquals("Organization", context.get(2).get("entity_type_name"));
        assertEquals(2, context.get(2).get("entity_type_id"));
    }

    @Test
    void filterExcludedEntityTypesRemapsIds() {
        List<Map<String, Object>> context = NodeOperations.buildEntityTypesContext(personAndOrganization());

        List<Map<String, Object>> filtered = NodeOperations.filterEntityTypesContext(context,
                Arrays.asList("Entity", "Person"));

        assertEquals(1, filtered.size());
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("entity_type_id", 0);
        expected.put("entity_type_name", "Organization");
        expected.put("entity_type_description", "A business or organization.");
        assertEquals(expected, filtered.get(0));
    }

    private static void summaries(TestHarness h, List<EntityNode> nodes, List<EpisodicNode> episodes,
            List<EpisodicNode> previous, NodeOperations.NodeSummaryFilter filter, Map<String, List<EntityEdge>> edges) {
        NodeOperations.extractEntitySummariesBatch(h.clients, nodes, episodes, previous, filter, edges, false, null,
                null, NodeOperations.MAX_NODES, CancellationToken.NONE);
    }

    private static Map<String, List<EntityEdge>> edges() {
        return new LinkedHashMap<>();
    }

    private static List<EpisodicNode> one() {
        return Collections.singletonList(episode());
    }

    private static String repeat(String s, int n) {
        return s.repeat(n);
    }

    @Test
    void summariesNoNodesNeedingSummarization() {
        TestHarness h = new TestHarness();
        EntityNode node = entity("Alice").summary("Alice is a person.").build();

        summaries(h, Collections.singletonList(node), null, null, null, edges());

        assertTrue(h.llm.calls.isEmpty());
        assertEquals("Alice is a person.", node.getSummary());
    }

    @Test
    void summariesShortSummaryWithEdgeFacts() {
        TestHarness h = new TestHarness();
        EntityNode node = entity("Alice").summary("Alice is a person.").uuid("alice-uuid").build();
        EntityEdge edge = TestHarness.edge("alice-uuid", "bob-uuid", "Alice works with Bob.");

        summaries(h, Collections.singletonList(node), null, null, null,
                NodeOperations.buildEdgesByNode(Collections.singletonList(edge)));

        assertTrue(h.llm.calls.isEmpty());
        assertEquals("Alice is a person.\nAlice works with Bob.", node.getSummary());
    }

    @Test
    void summariesLongSummaryNeedsLlm() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH,
                "{\"summaries\": [{\"name\": \"Alice\", \"summary\": \"Alice is a software engineer at Acme Corp.\"}]}");
        EntityNode node = entity("Alice").summary(repeat("Alice is a person. ", 200)).build();

        summaries(h, Collections.singletonList(node), one(), NONE, null, edges());

        assertEquals(1, h.llm.calls.size());
        assertEquals(ModelSize.SMALL, h.llm.calls.get(0).modelSize);
        assertEquals("Alice is a software engineer at Acme Corp.", node.getSummary());
        Map<String, Object> context = h.prompts.last(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH);
        assertEquals(Arrays.asList("entities", "episode_content", "previous_episodes", "entity_type_descriptions"),
                new ArrayList<>(context.keySet()));
    }

    @Test
    void summariesShouldSummarizeFilter() {
        TestHarness h = new TestHarness();

        summaries(h, Collections.singletonList(TestHarness.named("Alice")), one(), NONE, n -> false, edges());

        assertTrue(h.llm.calls.isEmpty());
    }

    @Test
    void summariesBatchMultipleNodes() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH, "{\"summaries\": [{\"name\": \"Alice\", "
                + "\"summary\": \"Alice summary.\"}, {\"name\": \"Bob\", \"summary\": \"Bob summary.\"}]}");
        String longSummary = repeat("X ", 1500);
        EntityNode alice = entity("Alice").summary(longSummary).build();
        EntityNode bob = entity("Bob").summary(longSummary).build();

        summaries(h, Arrays.asList(alice, bob), one(), NONE, null, edges());

        assertEquals(1, h.llm.calls.size());
        assertEquals("Alice summary.", alice.getSummary());
        assertEquals("Bob summary.", bob.getSummary());
    }

    @Test
    void summariesUnknownEntityInResponse() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH, "{\"summaries\": [{\"name\": "
                + "\"UnknownEntity\", \"summary\": \"Should be ignored.\"}, {\"name\": \"Alice\", \"summary\": "
                + "\"Alice summary.\"}]}");
        EntityNode alice = entity("Alice").summary(repeat("X ", 1500)).build();

        summaries(h, Collections.singletonList(alice), one(), NONE, null, edges());

        assertEquals("Alice summary.", alice.getSummary());
        assertTrue(h.logger.any(null, "unknown entity"));
    }

    @Test
    void summariesNoEpisodeAndNoSummary() {
        TestHarness h = new TestHarness();
        EntityNode node = TestHarness.named("Alice");

        summaries(h, Collections.singletonList(node), null, null, null, edges());

        assertTrue(h.llm.calls.isEmpty());
        assertEquals("", node.getSummary());
    }

    @Test
    void summariesFlightPartitioning() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH, "{\"summaries\": []}");
        String longSummary = repeat("X ", 1500);
        List<EntityNode> nodes = IntStream.range(0, 5)
                .mapToObj(i -> entity("Entity" + i).summary(longSummary).build()).collect(Collectors.toList());

        NodeOperations.extractEntitySummariesBatch(h.clients, nodes, one(), NONE, null, edges(), false, null, null, 2,
                CancellationToken.NONE);

        assertEquals(3, h.llm.calls.size());
    }

    @Test
    void summariesCaseInsensitiveNameMatching() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH,
                "{\"summaries\": [{\"name\": \"ALICE\", \"summary\": \"Alice summary from LLM.\"}]}");
        EntityNode node = entity("alice").summary(repeat("X ", 1500)).build();

        summaries(h, Collections.singletonList(node), one(), NONE, null, edges());

        assertEquals("Alice summary from LLM.", node.getSummary());
    }

    @Test
    void summariesSkipFactAppendingUsesEpisodePromptWithTypeDescriptions() {
        TestHarness h = new TestHarness();
        h.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_ENTITY_SUMMARIES_FROM_EPISODES,
                "{\"summaries\": [{\"name\": \"Alice\", \"summary\": \"Alice is a person.\"}]}");
        EntityNode node = entity("Alice").labels("Entity", "Person").summary("Short").build();
        Map<String, Class<?>> types = new LinkedHashMap<>();
        types.put("Person", Person.class);
        types.put("User", User.class);

        NodeOperations.extractEntitySummariesBatch(h.clients, Collections.singletonList(node), null, null, null,
                edges(), true, types, null, NodeOperations.MAX_NODES, CancellationToken.NONE);

        assertEquals("Alice is a person.", node.getSummary());
        Map<String, Object> context = h.prompts.last(PromptNames.EXTRACT_NODES_EXTRACT_ENTITY_SUMMARIES_FROM_EPISODES);
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("Person", "A human person.");
        expected.put("User", "A user of the system.");
        assertEquals(expected, context.get("entity_type_descriptions"));
        assertEquals("", context.get("episode_content"));
    }

    static Stream<Arguments> typeDescriptions() {
        return Stream.of(
                Arguments.of("A human person who interacts with the system.",
                        "A human person who interacts with the system."),
                Arguments.of("A human person.\n\nGOOD: Alice, Bob\nBAD: happiness", "A human person."),
                Arguments.of("First. Second. Third. Fourth should be dropped.", "First. Second. Third."),
                Arguments.of("A specific thing. It has properties. Use it wisely.\n\nGOOD: example",
                        "A specific thing. It has properties. Use it wisely."),
                Arguments.of("\n\nA location.\n\nGOOD: New York", "A location."),
                Arguments.of("A specific, named subject\nor knowledge domain.\n\nGOOD: cooking",
                        "A specific, named subject or knowledge domain."),
                Arguments.of("", ""),
                Arguments.of("A human person who interacts with the system",
                        "A human person who interacts with the system"),
                Arguments.of("A specific thing that a speaker likes, dislikes, wants, or has expressed an opinion "
                        + "about.\n\nGOOD: \"sushi\"\nBAD: do not use\n\nTrigger patterns: \"I love X\"",
                        "A specific thing that a speaker likes, dislikes, wants, or has expressed an opinion about."),
                Arguments.of("An entity used in e.g. medical contexts. It tracks Dr. Smith's patients.",
                        "An entity used in e.g. medical contexts. It tracks Dr. Smith's patients."),
                Arguments.of("Requires version 2.0 or higher. Must be certified.",
                        "Requires version 2.0 or higher. Must be certified."));
    }

    @ParameterizedTest
    @MethodSource("typeDescriptions")
    void truncateTypeDescription(String doc, String expected) {
        assertEquals(expected, NodeOperations.truncateTypeDescription(doc));
    }

    @Test
    void extractNodesHonoursCancellation() {
        TestHarness h = withExtraction("{\"extracted_entities\": []}");
        CancellationToken token = new CancellationToken();
        token.cancel();

        assertThrows(CancellationException.class, () -> NodeOperations.extractNodes(h.clients, episode(), NONE, null,
                null, null, token));
        assertTrue(h.llm.calls.isEmpty());
    }
}
