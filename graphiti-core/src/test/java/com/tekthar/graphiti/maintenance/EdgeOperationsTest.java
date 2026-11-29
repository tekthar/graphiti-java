// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_edge_operations.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.EdgeTestData.EMPTY_MAP;
import static com.tekthar.graphiti.maintenance.EdgeTestData.NO_DUPLICATES;
import static com.tekthar.graphiti.maintenance.EdgeTestData.NO_TIMESTAMPS;
import static com.tekthar.graphiti.maintenance.EdgeTestData.NO_TYPES;
import static com.tekthar.graphiti.maintenance.EdgeTestData.edge;
import static com.tekthar.graphiti.maintenance.EdgeTestData.episode;
import static com.tekthar.graphiti.maintenance.EdgeTestData.map;
import static com.tekthar.graphiti.maintenance.EdgeTestData.node;
import static com.tekthar.graphiti.maintenance.EdgeTestData.types;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.llm.MockLLMClient;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.Nullable;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class EdgeOperationsTest {
    @JsonClassDescription("Edge model stub for OCCURRED_AT.")
    static final class OccurredAtEdge {
    }

    @JsonClassDescription("A person works in a domain.")
    static final class WorksInEdge {
    }

    @JsonClassDescription("A term means something.")
    static final class MeansEdge {
    }

    @JsonClassDescription("Any entity mentions any other entity. No signature is declared.")
    static final class MentionsEdge {
    }

    @JsonClassDescription("A relationship between two people.")
    static final class InterpersonalRelationship {
    }

    @JsonClassDescription("A relationship indicating something is located in a place.")
    static final class LocatedIn {
    }

    @JsonClassDescription("Edge attribute schema mirroring a customer's EMPLOYMENT relation.")
    static final class EmploymentEdge {
        @Nullable
        String title;

        @Nullable
        String isCurrent;
    }

    @JsonClassDescription("Software is pinned at a version.")
    static final class PinnedAt {
    }

    @JsonClassDescription("One product integrates with another product.")
    static final class IntegratesWith {
    }

    private static final Map<String, Class<?>> SIGNATURE_EDGE_TYPES = types("WORKS_IN", WorksInEdge.class, "MEANS",
            MeansEdge.class, "MENTIONS", MentionsEdge.class);

    private static final Map<EdgeTypeSignature, List<String>> SIGNATURE_EDGE_TYPE_MAP = map("Person", "Domain",
            "WORKS_IN", "User", "Domain", "WORKS_IN", "Term", "Rule", "MEANS", "Term", "Domain", "MEANS");

    private static final List<EpisodicNode> NO_EPISODES = Collections.emptyList();

    private static List<EntityEdge> list(EntityEdge... edges) {
        return new ArrayList<>(Arrays.asList(edges));
    }

    private static List<String> uuids(List<EntityEdge> edges) {
        return edges.stream().map(EntityEdge::getUuid).collect(Collectors.toList());
    }

    private static List<String> names(List<EntityEdge> edges) {
        return edges.stream().map(EntityEdge::getName).collect(Collectors.toList());
    }

    private static List<EntityEdge> mockExistingEdges() {
        OffsetDateTime twoDaysAgo = OffsetDateTime.now(ZoneOffset.UTC).minusDays(2);
        return list(edge("source_uuid_3", "target_uuid_3", "Existing fact").name("existing_edge")
                .episodes("episode_3").createdAt(twoDaysAgo).validAt(twoDaysAgo).build());
    }

    private static EpisodicNode currentEpisode() {
        return episode("episode_1", "Current episode content");
    }

    private static EdgeOperations.ResolvedEdge resolveOne(GraphitiClients clients, EntityEdge extracted,
            List<EntityEdge> related, List<EntityEdge> existing, EpisodicNode episode,
            Map<String, Class<?>> candidates) {
        return EdgeOperations.resolveExtractedEdge(clients, extracted, related, existing, episode, candidates,
                CancellationToken.NONE);
    }

    private static EdgeOperations.ResolvedEdges resolveAll(GraphitiClients clients, List<EntityEdge> extracted,
            EpisodicNode episode, List<EntityNode> entities, Map<String, Class<?>> edgeTypes,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, boolean strict) {
        return EdgeOperations.resolveExtractedEdges(clients, extracted, episode, entities, edgeTypes, edgeTypeMap,
                null, strict, null, CancellationToken.NONE);
    }

    @Test
    void resolveExtractedEdgeExactFactShortCircuit() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EntityEdge extracted = edge("source_uuid", "target_uuid", "Related fact").episodes("episode_1").build();
        List<EntityEdge> related = list(edge("source_uuid", "target_uuid", " related FACT  ").name("related_edge")
                .episodes("episode_2").build());
        EpisodicNode episode = currentEpisode();

        EdgeOperations.ResolvedEdge result = resolveOne(s.clients, extracted, related, mockExistingEdges(), episode,
                null);

        assertSame(related.get(0), result.getResolvedEdge());
        assertEquals(1, result.getResolvedEdge().getEpisodes().stream().filter(e -> e.equals(episode.getUuid()))
                .count());
        assertTrue(result.getDuplicateEdges().isEmpty());
        assertTrue(result.getInvalidatedEdges().isEmpty());
        assertTrue(s.llm.calls.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void resolveExtractedEdgeMergesEpisodeProvenance(boolean exactMatch) {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EpisodicNode episode = episode("episode_2");
        EntityEdge extracted = edge("source_uuid", "target_uuid", exactMatch ? "Related fact" : "Extracted fact")
                .uuid("extracted-edge").episodes("episode_1", "episode_2").build();
        EntityEdge existing = edge("source_uuid", "target_uuid", "Related fact").uuid("existing-edge")
                .episodes("episode_0").createdAt(OffsetDateTime.now(ZoneOffset.UTC).minusDays(1)).build();
        s.llm.respond(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, "{\"duplicate_facts\": [0], \"contradicted_facts\": []}");

        EntityEdge resolved = resolveOne(s.clients, extracted, list(existing), list(), episode, null)
                .getResolvedEdge();
        assertSame(existing, resolved);
        assertEquals(Arrays.asList("episode_0", "episode_1", "episode_2"), resolved.getEpisodes());

        resolved = resolveOne(s.clients, extracted, list(existing), list(), episode, null).getResolvedEdge();
        assertEquals(Arrays.asList("episode_0", "episode_1", "episode_2"), resolved.getEpisodes());
        assertEquals(exactMatch ? 0 : 2, s.llm.calls.size());
    }

    @Test
    void resolveExtractedEdgeKeepsCallerAttributesWithoutSchema() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, NO_DUPLICATES)
                .respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityEdge extracted = edge("source_uuid", "target_uuid", "Customer viewed listing 42").name("VIEWED")
                .episodes("episode_1").attr("event_name", "car_viewed").attr("event_id", "42").build();

        EdgeOperations.ResolvedEdge result = resolveOne(s.clients, extracted, list(), mockExistingEdges(),
                currentEpisode(), null);

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("event_name", "car_viewed");
        expected.put("event_id", "42");
        assertEquals(expected, result.getResolvedEdge().getAttributes());
        assertTrue(result.getDuplicateEdges().isEmpty());
        assertTrue(result.getInvalidatedEdges().isEmpty());
    }

    @Test
    void resolveExtractedEdgeClearsAttributesWhenSchemaOmitsType() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, NO_DUPLICATES)
                .respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityEdge extracted = edge("source_uuid", "target_uuid", "Customer viewed listing 42").name("VIEWED")
                .episodes("episode_1").attr("event_name", "car_viewed").build();

        EdgeOperations.ResolvedEdge result = resolveOne(s.clients, extracted, list(), mockExistingEdges(),
                currentEpisode(), new HashMap<>());

        assertTrue(result.getResolvedEdge().getAttributes().isEmpty());
    }

    @Test
    void resolveExtractedEdgeSendsContinuousIndicesToTheLlm() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, NO_DUPLICATES)
                .respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityEdge extracted = edge("source_uuid", "target_uuid", "User likes yoga").build();
        EntityEdge related = edge("source_uuid", "target_uuid", "User enjoys yoga").build();
        EntityEdge existing = edge("x", "y", "User's yoga mat is blue").build();

        resolveOne(s.clients, extracted, list(related), list(existing), episode(), null);

        List<LlmCall> calls = s.llm.callsFor(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE);
        assertEquals(1, calls.size());
        String text = calls.get(0).text();
        assertTrue(text.contains("<EXISTING FACTS>\n[{'idx': 0, 'fact': 'User enjoys yoga'}]\n</EXISTING FACTS>"));
        assertTrue(text.contains("<FACT INVALIDATION CANDIDATES>\n[{'idx': 1, 'fact': \"User's yoga mat is blue\"}]\n"
                + "</FACT INVALIDATION CANDIDATES>"));
        assertTrue(text.contains("<NEW FACT>\nUser likes yoga\n</NEW FACT>"));
        assertEquals(ModelSize.SMALL, calls.get(0).modelSize);
    }

    @Test
    void resolveExtractedEdgesKeepsUnknownNames() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityNode source = node("source_uuid", "User Node", "User");
        EntityNode target = node("target_uuid", "Topic Node", "Topic");
        EntityEdge extracted = edge(source.getUuid(), target.getUuid(), "User interacted with topic")
                .name("INTERACTED_WITH").build();

        EdgeOperations.ResolvedEdges result = resolveAll(s.clients, list(extracted), episode(),
                Arrays.asList(source, target), types("OCCURRED_AT", OccurredAtEdge.class),
                map("Event", "Entity", "OCCURRED_AT"), false);

        assertEquals("INTERACTED_WITH", result.getResolvedEdges().get(0).getName());
        assertTrue(result.getInvalidatedEdges().isEmpty());
        assertEquals(result.getResolvedEdges(), result.getNewEdges());
    }

    private static EntityNode signatureNode(String uuid, String label) {
        return node(uuid, uuid, label);
    }

    private static EntityEdge signatureEdge(String name, EntityNode source, EntityNode target) {
        return edge(source.getUuid(), target.getUuid(), source.getName() + " " + name + " " + target.getName())
                .name(name).attr("note", "x").build();
    }

    private static EdgeOperations.SignedEdges enforce(List<EntityEdge> edges, List<EntityNode> nodes,
            boolean strict) {
        Map<String, EntityNode> map = new HashMap<>();
        for (EntityNode n : nodes) {
            map.put(n.getUuid(), n);
        }
        List<Map<String, Class<?>>> edgeTypesLst = new ArrayList<>();
        for (EntityEdge e : edges) {
            edgeTypesLst.add(EdgeOperations.edgeTypesForEndpoints(e, map, SIGNATURE_EDGE_TYPES,
                    SIGNATURE_EDGE_TYPE_MAP));
        }
        return EdgeOperations.enforceEdgeTypeSignatures(edges, edgeTypesLst, SIGNATURE_EDGE_TYPE_MAP, strict);
    }

    @Test
    void enforceEdgeTypeSignaturesKeepsMatchingCustomEdge() {
        EntityNode person = signatureNode("person", "Person");
        EntityNode domain = signatureNode("domain", "Domain");
        EntityEdge edge = signatureEdge("WORKS_IN", person, domain);

        for (boolean strict : new boolean[] {true, false}) {
            EdgeOperations.SignedEdges kept = enforce(list(edge), Arrays.asList(person, domain), strict);
            assertEquals(list(edge), kept.getEdges());
            assertEquals("WORKS_IN", edge.getName());
            assertEquals("x", edge.getAttributes().get("note"));
            assertEquals(Collections.singletonList(types("WORKS_IN", WorksInEdge.class)), kept.getEdgeTypes());
        }
    }

    @Test
    void enforceEdgeTypeSignaturesAcceptsAnyDeclaredSignature() {
        EntityNode user = signatureNode("user", "User");
        EntityNode term = signatureNode("term", "Term");
        EntityNode domain = signatureNode("domain", "Domain");
        List<EntityEdge> edges = list(signatureEdge("WORKS_IN", user, domain), signatureEdge("MEANS", term, domain));

        EdgeOperations.SignedEdges kept = enforce(edges, Arrays.asList(user, term, domain), true);

        assertEquals(Arrays.asList("WORKS_IN", "MEANS"), names(kept.getEdges()));
    }

    @Test
    void enforceEdgeTypeSignaturesStrictDropsMismatchedCustomEdge() {
        EntityNode person = signatureNode("person", "Person");
        EntityNode org = signatureNode("org", "Organization");
        EntityNode validDomain = signatureNode("domain", "Domain");
        EntityEdge wrong = signatureEdge("WORKS_IN", person, org);
        EntityEdge valid = signatureEdge("WORKS_IN", person, validDomain);

        EdgeOperations.SignedEdges kept = enforce(list(wrong, valid), Arrays.asList(person, org, validDomain), true);

        assertEquals(list(valid), kept.getEdges());
        assertEquals(Collections.singletonList(types("WORKS_IN", WorksInEdge.class)), kept.getEdgeTypes());
    }

    @Test
    void enforceEdgeTypeSignaturesNonStrictRenamesMismatchedCustomEdge() {
        EntityNode person = signatureNode("person", "Person");
        EntityNode org = signatureNode("org", "Organization");
        EntityEdge wrong = signatureEdge("WORKS_IN", person, org);

        EdgeOperations.SignedEdges kept = enforce(list(wrong), Arrays.asList(person, org), false);

        assertEquals(list(wrong), kept.getEdges());
        assertEquals(EdgeOperations.DEFAULT_EDGE_NAME, wrong.getName());
        assertTrue(wrong.getAttributes().isEmpty());
        assertEquals(1, kept.getEdgeTypes().size());
        assertTrue(kept.getEdgeTypes().get(0).isEmpty());
    }

    @Test
    void enforceEdgeTypeSignaturesIgnoresNonCustomNames() {
        EntityNode person = signatureNode("person", "Person");
        EntityNode org = signatureNode("org", "Organization");
        EntityEdge edge = signatureEdge("EMPLOYED_BY", person, org);

        for (boolean strict : new boolean[] {true, false}) {
            EdgeOperations.SignedEdges kept = enforce(list(edge), Arrays.asList(person, org), strict);
            assertEquals(list(edge), kept.getEdges());
            assertEquals("EMPLOYED_BY", edge.getName());
        }
    }

    @Test
    void enforceEdgeTypeSignaturesIgnoresCustomTypeWithoutSignature() {
        EntityNode person = signatureNode("person", "Person");
        EntityNode org = signatureNode("org", "Organization");
        EntityEdge edge = signatureEdge("MENTIONS", person, org);

        for (boolean strict : new boolean[] {true, false}) {
            EdgeOperations.SignedEdges kept = enforce(list(edge), Arrays.asList(person, org), strict);
            assertEquals(list(edge), kept.getEdges());
            assertEquals("MENTIONS", edge.getName());
            assertEquals("x", edge.getAttributes().get("note"));
            assertEquals(1, kept.getEdgeTypes().size());
            assertTrue(kept.getEdgeTypes().get(0).isEmpty());
        }
    }

    @Test
    void enforceEdgeTypeSignaturesTreatsUnknownEndpointAsGenericEntity() {
        EntityNode person = signatureNode("person", "Person");
        EntityNode missing = signatureNode("missing", "Domain");
        EntityEdge edge = signatureEdge("WORKS_IN", person, missing);

        EdgeOperations.SignedEdges kept = enforce(list(edge), Collections.singletonList(person), true);

        assertTrue(kept.getEdges().isEmpty());
    }

    @Test
    void resolveExtractedEdgesAppliesSignatureBeforeDedupe() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityNode person = signatureNode("person", "Person");
        EntityNode org = signatureNode("org", "Organization");
        EntityNode domain = signatureNode("domain", "Domain");
        EntityEdge wrong = signatureEdge("WORKS_IN", person, org);
        EntityEdge valid = signatureEdge("WORKS_IN", person, domain);
        EpisodicNode episode = episode();

        EdgeOperations.ResolvedEdges result = resolveAll(s.clients, list(wrong, valid), episode,
                Arrays.asList(person, org, domain), SIGNATURE_EDGE_TYPES, SIGNATURE_EDGE_TYPE_MAP, true);

        assertEquals(Collections.singletonList(valid.getUuid()), uuids(result.getResolvedEdges()));
        assertEquals(result.getResolvedEdges(), result.getNewEdges());
        assertEquals(Collections.singletonList(valid.getFact()), s.embedder.batches.get(0));

        EntityEdge renamed = signatureEdge("WORKS_IN", person, org);
        result = resolveAll(s.clients, list(renamed), episode, Arrays.asList(person, org), SIGNATURE_EDGE_TYPES,
                SIGNATURE_EDGE_TYPE_MAP, false);

        assertEquals(Collections.singletonList(EdgeOperations.DEFAULT_EDGE_NAME), names(result.getResolvedEdges()));

        // Same endpoints and fact, different names: the mismatched name is dropped first, so the exact-fact dedupe
        // keeps the valid one.
        EntityNode term = signatureNode("term", "Term");
        EntityEdge sameFactWrong = signatureEdge("WORKS_IN", term, domain);
        EntityEdge sameFactValid = signatureEdge("MEANS", term, domain);
        sameFactValid.setFact(sameFactWrong.getFact());
        result = resolveAll(s.clients, list(sameFactWrong, sameFactValid), episode, Arrays.asList(term, domain),
                SIGNATURE_EDGE_TYPES, SIGNATURE_EDGE_TYPE_MAP, true);

        assertEquals(1, result.getResolvedEdges().size());
        assertEquals(sameFactValid.getUuid(), result.getResolvedEdges().get(0).getUuid());
        assertEquals("MEANS", result.getResolvedEdges().get(0).getName());
    }

    @Test
    void resolveExtractedEdgeUsesIntegerIndicesForDuplicates() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE,
                "{\"duplicate_facts\": [0, 1], \"contradicted_facts\": []}");
        EntityEdge extracted = edge("source_uuid", "target_uuid", "User likes yoga").build();
        EpisodicNode episode = episode();
        EntityEdge related0 = edge("source_uuid", "target_uuid", "User enjoys yoga").episodes("episode_1").build();
        EntityEdge related1 = edge("source_uuid", "target_uuid", "User practices yoga").episodes("episode_2").build();
        EntityEdge related2 = edge("source_uuid", "target_uuid", "User loves swimming").episodes("episode_3").build();

        EdgeOperations.ResolvedEdge result = resolveOne(s.clients, extracted, list(related0, related1, related2),
                list(), episode, null);

        assertEquals(1, s.llm.calls.size());
        assertEquals(2, result.getDuplicateEdges().size());
        assertTrue(result.getDuplicateEdges().contains(related0));
        assertTrue(result.getDuplicateEdges().contains(related1));
        assertTrue(result.getInvalidatedEdges().isEmpty());
        assertEquals(related0.getUuid(), result.getResolvedEdge().getUuid());
        assertTrue(result.getResolvedEdge().getEpisodes().contains(episode.getUuid()));
    }

    @Test
    void resolveExtractedEdgesFastPathDeduplication() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityNode source = node("source_uuid", "Assistant");
        EntityNode target = node("target_uuid", "User");
        EntityEdge edge1 = edge(source.getUuid(), target.getUuid(), "assistant recommends yoga poses")
                .name("recommends").build();
        EntityEdge edge2 = edge(source.getUuid(), target.getUuid(), "  Assistant Recommends YOGA Poses  ")
                .name("recommends").build();
        EntityEdge edge3 = edge(source.getUuid(), target.getUuid(), "assistant recommends yoga poses")
                .name("recommends").build();

        EdgeOperations.ResolvedEdges result = resolveAll(s.clients, list(edge1, edge2, edge3), episode(),
                Arrays.asList(source, target), NO_TYPES, EMPTY_MAP, false);

        // One fact left to resolve: one timestamp call.
        assertEquals(1, s.llm.callsFor(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS).size());
        assertEquals(1, result.getResolvedEdges().size());
        assertTrue(result.getInvalidatedEdges().isEmpty());
        assertEquals(result.getResolvedEdges(), result.getNewEdges());
    }

    static Stream<Arguments> reverseDirectionCases() {
        return Stream.of(
                Arguments.of("  Assistant Recommends YOGA Poses  ", "recommends", Arrays.asList("edge-1")),
                Arguments.of("assistant likes yoga poses", "recommends", Arrays.asList("edge-1", "edge-2")),
                Arguments.of("  Assistant Recommends YOGA Poses  ", "recommended_by",
                        Arrays.asList("edge-1", "edge-2")));
    }

    @ParameterizedTest
    @MethodSource("reverseDirectionCases")
    void resolveExtractedEdgesFastPathDeduplicatesReverseDirectionByFact(String reverseFact, String reverseName,
            List<String> expectedEdgeUuids) {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        s.driver.edgeSearchOverride = f -> new ArrayList<>();
        EntityNode source = node("source_uuid", "Assistant");
        EntityNode target = node("target_uuid", "User");
        EntityEdge edge1 = edge(source.getUuid(), target.getUuid(), "assistant recommends yoga poses")
                .name("recommends").uuid("edge-1").build();
        EntityEdge edge2 = edge(target.getUuid(), source.getUuid(), reverseFact).name(reverseName).uuid("edge-2")
                .build();

        EdgeOperations.ResolvedEdges result = resolveAll(s.clients, list(edge1, edge2), episode(),
                Arrays.asList(source, target), NO_TYPES, EMPTY_MAP, false);

        assertEquals(expectedEdgeUuids, uuids(result.getResolvedEdges()));
        assertSame(edge1, result.getResolvedEdges().get(0));
        assertEquals(expectedEdgeUuids.size(), s.llm.callsFor(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS).size());
        assertEquals(2 * expectedEdgeUuids.size(), s.driver.searchFiltersUsed().size());
        assertTrue(result.getInvalidatedEdges().isEmpty());
        assertEquals(result.getResolvedEdges(), result.getNewEdges());
    }

    @Test
    void extractEdgesShowsEveryEdgeTypeSignature() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, "{\"edges\": []}");
        Map<EdgeTypeSignature, List<String>> edgeTypeMap = map("Person", "Person", "InterpersonalRelationship",
                "Person", "Entity", "InterpersonalRelationship", "Person", "City", "LocatedIn", "Entity", "City",
                "LocatedIn");
        Map<String, Class<?>> edgeTypes = types("InterpersonalRelationship", InterpersonalRelationship.class,
                "LocatedIn", LocatedIn.class, "Unmapped", MentionsEdge.class);

        EdgeOperations.extractEdges(s.clients, episode(), list2(node("a", "Alice", "Person")), NO_EPISODES,
                edgeTypeMap, "group_1", edgeTypes, false, null, CancellationToken.NONE);

        assertEquals(1, s.llm.calls.size());
        String text = s.llm.calls.get(0).text();
        assertTrue(text.contains("{\"fact_type_name\": \"InterpersonalRelationship\", \"fact_type_signatures\": "
                + "[[\"Person\", \"Person\"], [\"Person\", \"Entity\"]], \"fact_type_description\": \"A relationship "
                + "between two people.\"}"), text);
        assertTrue(text.contains("{\"fact_type_name\": \"LocatedIn\", \"fact_type_signatures\": [[\"Person\", "
                + "\"City\"], [\"Entity\", \"City\"]]"));
        assertTrue(text.contains("{\"fact_type_name\": \"Unmapped\", \"fact_type_signatures\": [[\"Entity\", "
                + "\"Entity\"]]"));
    }

    private static List<EntityNode> list2(EntityNode... nodes) {
        return new ArrayList<>(Arrays.asList(nodes));
    }

    private static String extractedEdgesResponse(String[]... edges) {
        StringBuilder sb = new StringBuilder("{\"edges\": [");
        for (int i = 0; i < edges.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append("{\"source_entity_name\": \"").append(edges[i][0]).append("\", \"target_entity_name\": \"")
                    .append(edges[i][1]).append("\", \"relation_type\": \"").append(edges[i][2])
                    .append("\", \"fact\": \"").append(edges[i][3])
                    .append("\", \"valid_at\": null, \"invalid_at\": null, \"episode_indices\": [0]}");
        }
        return sb.append("]}").toString();
    }

    private static EdgeOperations.ExtractedEdgesResult extract(GraphitiClients clients, EpisodicNode episode,
            List<EntityNode> nodes, Map<EdgeTypeSignature, List<String>> map, String groupId,
            Map<String, Class<?>> edgeTypes, boolean strict) {
        return EdgeOperations.extractEdges(clients, episode, nodes, NO_EPISODES, map, groupId, edgeTypes, strict,
                null, CancellationToken.NONE);
    }

    @Test
    void extractEdgesKeepsSelfEdges() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, extractedEdgesResponse(
                new String[] {"Alice", "Bob", "CONGRATULATED", "Alice congratulated Bob"},
                new String[] {"Alice", "Alice", "FEELS_HAPPY", "Alice feels happy"}));
        EntityNode alice = node("alice_uuid", "Alice", "Person");
        EntityNode bob = node("bob_uuid", "Bob", "Person");

        EdgeOperations.ExtractedEdgesResult result = extract(s.clients,
                episode("ep_uuid", "Alice congratulated Bob. Alice feels happy."), list2(alice, bob), EMPTY_MAP,
                "group_1", null, false);

        Set<List<String>> actual = result.getEdges().stream()
                .map(e -> Arrays.asList(e.getSourceNodeUuid(), e.getTargetNodeUuid(), e.getName()))
                .collect(Collectors.toSet());
        assertEquals(new HashSet<>(Arrays.asList(Arrays.asList("alice_uuid", "bob_uuid", "CONGRATULATED"),
                Arrays.asList("alice_uuid", "alice_uuid", "FEELS_HAPPY"))), actual);
    }

    @Test
    void extractEdgesKeepsValidEdgesWithSameNameDifferentNodes() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE,
                extractedEdgesResponse(new String[] {"Alice", "Paris", "LIVES_IN", "Alice lives in Paris"}));
        EntityNode alice = node("alice_uuid", "Alice", "Person");
        EntityNode paris = node("paris_uuid", "Paris", "City");

        EdgeOperations.ExtractedEdgesResult result = extract(s.clients, episode("ep_uuid", "Alice lives in Paris."),
                list2(alice, paris), EMPTY_MAP, "group_1", null, false);

        assertEquals(1, result.getEdges().size());
        assertEquals("alice_uuid", result.getEdges().get(0).getSourceNodeUuid());
        assertEquals("paris_uuid", result.getEdges().get(0).getTargetNodeUuid());
    }

    @Test
    void extractEdgesMaterializesMissingTargetEndpoint() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, extractedEdgesResponse(
                new String[] {"AMI", "version 2.18.1", "PINNED_AT", "AMI is pinned at version 2.18.1."}));
        EntityNode ami = node("ami_uuid", "AMI");
        List<EntityNode> nodes = list2(ami);

        EdgeOperations.ExtractedEdgesResult result = extract(s.clients,
                episode("ep_uuid", "AMI is pinned at version 2.18.1."), nodes, EMPTY_MAP, "group_1", null, false);

        assertEquals(1, result.getEdges().size());
        EntityEdge edge = result.getEdges().get(0);
        assertEquals("PINNED_AT", edge.getName());
        assertEquals("ami_uuid", edge.getSourceNodeUuid());
        assertEquals(new HashSet<>(Arrays.asList("AMI", "version 2.18.1")),
                nodes.stream().map(EntityNode::getName).collect(Collectors.toSet()));
        assertEquals(1, result.getMaterializedNodes().size());
        EntityNode node = result.getMaterializedNodes().get(0);
        assertEquals("version 2.18.1", node.getName());
        assertEquals("group_1", node.getGroupId());
        assertEquals(node.getUuid(), edge.getTargetNodeUuid());
        assertNotEquals(edge.getSourceNodeUuid(), edge.getTargetNodeUuid());
    }

    @Test
    void extractEdgesDoesNotKeepOrphansWhenEdgeFiltered() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, extractedEdgesResponse(
                new String[] {"AMI", "version 2.18.1", "NOT_IN_ONTOLOGY", "AMI is pinned at version 2.18.1."}));
        List<EntityNode> nodes = list2(node("ami_uuid", "AMI"));

        EdgeOperations.ExtractedEdgesResult result = extract(s.clients,
                episode("ep_uuid", "AMI is pinned at version 2.18.1."), nodes, map("Entity", "Entity", "PINNED_AT"),
                "group_1", types("PINNED_AT", PinnedAt.class), true);

        assertTrue(result.getEdges().isEmpty());
        assertTrue(result.getMaterializedNodes().isEmpty());
        assertEquals(Collections.singletonList("AMI"),
                nodes.stream().map(EntityNode::getName).collect(Collectors.toList()));
    }

    @Test
    void extractEdgesStrictEdgeTypesFiltersDerivedRelations() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, extractedEdgesResponse(
                new String[] {"Atlas Home Robot", "Acme Smart Hub", "INTEGRATES_WITH",
                    "Atlas Home Robot integrates with Acme Smart Hub."},
                new String[] {"Atlas Home Robot", "Acme Smart Hub", "SOLD_WITH",
                    "Atlas Home Robot is sold with Acme Smart Hub."}));
        EntityNode atlas = node("atlas_uuid", "Atlas Home Robot", "Entity", "Product");
        EntityNode hub = node("hub_uuid", "Acme Smart Hub", "Entity", "Product");

        EdgeOperations.ExtractedEdgesResult result = extract(s.clients,
                episode("ep_uuid", "Atlas Home Robot integrates with Acme Smart Hub."), list2(atlas, hub),
                map("Product", "Product", "INTEGRATES_WITH"), "group_1",
                types("INTEGRATES_WITH", IntegratesWith.class), true);

        assertEquals(Collections.singletonList("INTEGRATES_WITH"), names(result.getEdges()));
        String text = s.llm.calls.get(0).text();
        assertTrue(text.contains("If a relationship does not match any FACT_TYPE, skip it"));
        assertTrue(text.contains("Do not derive a new relation_type"));
    }

    @Test
    void extractEdgesStrictWithoutEdgeTypesExtractsNothing() {
        EdgeTestData.Setup s = EdgeTestData.clients();

        EdgeOperations.ExtractedEdgesResult result = extract(s.clients, episode(), list2(node("a", "A")), EMPTY_MAP,
                "", null, true);

        assertTrue(result.getEdges().isEmpty());
        assertTrue(result.getMaterializedNodes().isEmpty());
        assertTrue(s.llm.calls.isEmpty());
    }

    @Test
    void extractEdgesBuildsTheUpstreamContext() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, "{\"edges\": []}");
        EpisodicNode previous = episode("prev", "Earlier message",
                OffsetDateTime.of(2025, 1, 2, 9, 30, 15, 0, ZoneOffset.UTC));
        EpisodicNode episode = episode("ep", "Alice met Bob",
                OffsetDateTime.of(2025, 1, 3, 9, 30, 15, 0, ZoneOffset.UTC), "episode_group");

        EdgeOperations.extractEdges(s.clients, episode, list2(node("a", "Alice", "Entity", "Person")),
                Collections.singletonList(previous), EMPTY_MAP, "", null, false, "Be careful.",
                CancellationToken.NONE);

        assertEquals(1, s.llm.calls.size());
        LlmCall call = s.llm.calls.get(0);
        assertEquals("episode_group", call.groupId);
        assertEquals(Integer.valueOf(EdgeOperations.EXTRACT_EDGES_MAX_TOKENS), call.maxTokens);
        String text = call.text();
        assertTrue(text.contains(
                "[{\"content\": \"Earlier message\", \"timestamp\": \"2025-01-02T09:30:15+00:00\"}]"));
        assertTrue(text.contains("<CURRENT_MESSAGE>\nAlice met Bob\n</CURRENT_MESSAGE>"));
        assertTrue(text.contains("[{\"name\": \"Alice\", \"entity_types\": [\"Entity\", \"Person\"]}]"));
        assertTrue(text.contains("2025-01-03 09:30:15+00:00  # ISO 8601"), text);
        assertTrue(text.contains("Be careful."));
        assertFalse(text.contains("Episode Attribution"));
        assertFalse(text.contains("<FACT_TYPES>"));
    }

    @Test
    void extractEdgesSeveralEpisodesAttributeFactsAndDates() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        OffsetDateTime t0 = OffsetDateTime.of(2025, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime t1 = OffsetDateTime.of(2025, 2, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, "{\"edges\": ["
                + "{\"source_entity_name\": \"alice\", \"target_entity_name\": \" Bob \", \"relation_type\": \"KNOWS\","
                + " \"fact\": \"Alice knows Bob\", \"valid_at\": \"2024-12-31T00:00:00Z\", \"invalid_at\": \"not a date\","
                + " \"episode_indices\": [1, 7]},"
                + "{\"source_entity_name\": \"Alice\", \"target_entity_name\": \"Bob\", \"relation_type\": \"WILL_MEET\","
                + " \"fact\": \"Alice will meet Bob by March 2026\", \"valid_at\": \"2026-03-01T00:00:00Z\","
                + " \"invalid_at\": \"2026-03-01T00:00:00Z\", \"episode_indices\": [9]},"
                + "{\"source_entity_name\": \"\", \"target_entity_name\": \"Bob\", \"relation_type\": \"X\","
                + " \"fact\": \"dropped\", \"episode_indices\": [0]},"
                + "{\"source_entity_name\": \"Alice\", \"target_entity_name\": \"Bob\", \"relation_type\": \"X\","
                + " \"fact\": \"   \", \"episode_indices\": [0]}]}");
        List<EpisodicNode> episodes = Arrays.asList(episode("e0", "first", t0), episode("e1", "second", t1));

        EdgeOperations.ExtractedEdgesResult result = EdgeOperations.extractEdges(s.clients, episodes,
                list2(node("a", "Alice"), node("b", "Bob")), NO_EPISODES, EMPTY_MAP, "g", null, false, null,
                CancellationToken.NONE);

        String text = s.llm.calls.get(0).text();
        assertTrue(text.contains("8. **Episode Attribution**"));
        assertTrue(text.contains("[Episode 0] (timestamp: 2025-01-01T00:00:00+00:00)\nfirst"));
        assertTrue(text.contains("2025-02-01 00:00:00+00:00  # ISO 8601"));

        List<EntityEdge> edges = result.getEdges();
        assertEquals(2, edges.size());
        EntityEdge knows = edges.get(0);
        assertEquals(Arrays.asList("a", "b", "g"),
                Arrays.asList(knows.getSourceNodeUuid(), knows.getTargetNodeUuid(), knows.getGroupId()));
        assertEquals(Collections.singletonList("e1"), knows.getEpisodes());
        assertEquals(t1, knows.getReferenceTime());
        assertEquals(OffsetDateTime.of(2024, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC), knows.getValidAt());
        assertNull(knows.getInvalidAt());

        // Out-of-range indices fall back to every episode and the primary reference time; the future-tense fact is
        // valid from the reference time and its soft deadline is not an end date.
        EntityEdge meet = edges.get(1);
        assertEquals(Arrays.asList("e0", "e1"), meet.getEpisodes());
        assertEquals(t0, meet.getReferenceTime());
        assertEquals(t0, meet.getValidAt());
        assertNull(meet.getInvalidAt());
    }

    @Test
    void resolveExtractedEdgeOvercapAttributePreservesPrior() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        String bleed = ("true (implied by context, but no new information explicitly stated. I should ideally remove "
                + "it or set it to null. However, the instruction is to preserve existing values...) ").repeat(30);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("title", "Senior Engineer");
        response.put("is_current", bleed);
        s.llm.on(PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES, call -> response)
                .respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityEdge extracted = edge("person_uuid", "company_uuid", "Sam was promoted to Senior Engineer at Northwind")
                .name("EMPLOYMENT").attr("title", "Engineer").attr("is_current", "true").build();

        EdgeOperations.ResolvedEdge result = resolveOne(s.clients, extracted, list(), list(),
                episode("episode_uuid", "Sam was promoted to Senior Engineer."),
                types("EMPLOYMENT", EmploymentEdge.class));

        assertEquals("Senior Engineer", result.getResolvedEdge().getAttributes().get("title"));
        assertEquals("true", result.getResolvedEdge().getAttributes().get("is_current"));
        assertTrue(result.getDuplicateEdges().isEmpty());
        assertTrue(result.getInvalidatedEdges().isEmpty());

        List<LlmCall> calls = s.llm.callsFor(PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES);
        assertEquals(1, calls.size());
        assertEquals(EmploymentEdge.class, calls.get(0).responseModel);
        assertTrue(calls.get(0).attributeExtraction);
        assertTrue(calls.get(0).text().contains("{\"title\": \"Engineer\", \"is_current\": \"true\"}"));
    }

    @Test
    void resolveExtractedEdgeKeepsInitialNullAttributes() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES,
                "{\"title\": \"Senior Engineer\", \"is_current\": null}")
                .respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityEdge extracted = edge("person_uuid", "company_uuid", "Sam is a Senior Engineer at Northwind")
                .name("EMPLOYMENT").build();

        EdgeOperations.ResolvedEdge result = resolveOne(s.clients, extracted, list(), list(), episode(),
                types("EMPLOYMENT", EmploymentEdge.class));

        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("title", "Senior Engineer");
        expected.put("is_current", null);
        assertEquals(expected, result.getResolvedEdge().getAttributes());
        assertTrue(result.getDuplicateEdges().isEmpty());
        assertTrue(result.getInvalidatedEdges().isEmpty());
    }

    @Test
    void resolveExtractedEdgesDedupesAgainstReverseDirection() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EntityEdge reverseEdge = edge("target_uuid", "source_uuid", "Yoga is liked by the user").name("liked_by")
                .uuid("reverse_0").createdAt(OffsetDateTime.now(ZoneOffset.UTC).minusDays(1)).build();
        s.driver.edgeSearchOverride = f -> f.getEdgeSourceNodeUuids() != null ? list(reverseEdge) : list();
        s.llm.respond(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, "{\"duplicate_facts\": [0], \"contradicted_facts\": []}");
        EntityEdge extracted = edge("source_uuid", "target_uuid", "User likes yoga").name("likes").build();
        EpisodicNode episode = episode();

        EdgeOperations.ResolvedEdges result = resolveAll(s.clients, list(extracted), episode,
                Arrays.asList(node("source_uuid", "User"), node("target_uuid", "Yoga")), NO_TYPES, EMPTY_MAP, false);

        assertEquals(reverseEdge.getUuid(), result.getResolvedEdges().get(0).getUuid());
        assertTrue(result.getResolvedEdges().get(0).getEpisodes().contains(episode.getUuid()));
        assertTrue(result.getInvalidatedEdges().isEmpty());
        assertTrue(result.getNewEdges().isEmpty());
    }

    private static EntityEdge candidateEdge(int idx, String fact, String source, String target) {
        return edge(source, target, fact).name("relates_to").uuid("candidate_" + idx).build();
    }

    @Test
    void samePairEdgesKeepsBothOrientationsDropsStrays() {
        EntityEdge extracted = candidateEdge(0, "fact", "a", "b");
        EntityEdge forward = candidateEdge(1, "forward", "a", "b");
        EntityEdge reverse = candidateEdge(2, "reverse", "b", "a");
        EntityEdge selfLoop = candidateEdge(3, "self loop", "a", "a");
        EntityEdge stray = candidateEdge(4, "stray", "a", "c");

        List<EntityEdge> result = EdgeOperations.samePairEdges(extracted,
                Arrays.asList(forward, reverse, selfLoop, stray));

        assertEquals(Arrays.asList("candidate_1", "candidate_2"), uuids(result));
    }

    @Test
    void samePairEdgesSelfLoopPair() {
        EntityEdge extracted = candidateEdge(0, "fact", "a", "a");
        EntityEdge selfLoop = candidateEdge(1, "self loop", "a", "a");
        EntityEdge other = candidateEdge(2, "other", "a", "b");

        List<EntityEdge> result = EdgeOperations.samePairEdges(extracted, Arrays.asList(selfLoop, other));

        assertEquals(Collections.singletonList("candidate_1"), uuids(result));
    }

    @Test
    void pairSearchFilterSetsBothEndpointLists() {
        SearchFilters filter = EdgeOperations.pairSearchFilter(
                edge("source_uuid", "target_uuid", "Test fact").episodes("episode_1").build());

        assertEquals(Arrays.asList("source_uuid", "target_uuid"), filter.getEdgeSourceNodeUuids());
        assertEquals(Arrays.asList("source_uuid", "target_uuid"), filter.getEdgeTargetNodeUuids());
        assertNull(filter.getEdgeUuids());
    }

    @Test
    void resolveExtractedEdgesPairScopesDuplicateSearch() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EntityEdge existing = candidateEdge(0, "User likes yoga", "source_uuid", "target_uuid");
        s.driver.edgeSearchOverride = f -> f.getEdgeSourceNodeUuids() != null ? list(existing) : list();
        EntityEdge extracted = edge("source_uuid", "target_uuid", "  user LIKES yoga ").name("likes").build();

        EdgeOperations.ResolvedEdges result = resolveAll(s.clients, list(extracted), episode(),
                Arrays.asList(node("source_uuid", "User"), node("target_uuid", "Yoga")), NO_TYPES, EMPTY_MAP, false);

        // Exactly two searches: the pair-scoped duplicate search, then the graph-wide invalidation search.
        List<SearchFilters> filters = s.driver.searchFiltersUsed();
        assertEquals(2, filters.size());
        assertEquals(Arrays.asList("source_uuid", "target_uuid"), filters.get(0).getEdgeSourceNodeUuids());
        assertEquals(Arrays.asList("source_uuid", "target_uuid"), filters.get(0).getEdgeTargetNodeUuids());
        assertNull(filters.get(1).getEdgeSourceNodeUuids());
        assertNull(filters.get(1).getEdgeUuids());
        // Resolved by the exact-fact fast path.
        assertEquals(existing.getUuid(), result.getResolvedEdges().get(0).getUuid());
        assertTrue(result.getInvalidatedEdges().isEmpty());
    }

    @Test
    void resolveExtractedEdgesMergesOverrideCandidates() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.driver.edgeSearchOverride = f -> new ArrayList<>();
        EntityEdge overrideEdge = edge("source_uuid", "target_uuid", "User likes yoga").name("likes")
                .uuid("override_edge").build();
        EntityEdge otherGroup = edge("source_uuid", "target_uuid", "User likes yoga").name("likes")
                .uuid("other_group").group("group_2").build();
        EntityEdge extracted = edge("source_uuid", "target_uuid", "User likes yoga").name("likes").build();

        EdgeOperations.ResolvedEdges result = EdgeOperations.resolveExtractedEdges(s.clients, list(extracted),
                episode(), Arrays.asList(node("source_uuid", "User"), node("target_uuid", "Yoga")), NO_TYPES,
                EMPTY_MAP, list(otherGroup, overrideEdge), false, null, CancellationToken.NONE);

        // The override joined the duplicate candidates, so the exact-fact fast path picked it with no LLM call.
        assertEquals(1, result.getResolvedEdges().size());
        assertSame(overrideEdge, result.getResolvedEdges().get(0));
        assertTrue(result.getNewEdges().isEmpty());
        assertTrue(s.llm.calls.isEmpty());
    }

    @Test
    void resolveExtractedEdgesReusesFactEmbeddingForSearches() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EntityEdge extracted = edge("source_uuid", "target_uuid", "User likes yoga").name("likes").build();

        resolveAll(s.clients, list(extracted), episode(),
                Arrays.asList(node("source_uuid", "User"), node("target_uuid", "Yoga")), NO_TYPES, EMPTY_MAP, false);

        // Duplicate search + invalidation search, both with the precomputed vector.
        List<float[]> vectors = new ArrayList<>();
        synchronized (s.driver.edgeSearches) {
            for (EdgeSearchCall c : s.driver.edgeSearches) {
                if (c.kind.equals("similarity")) {
                    vectors.add(c.vector);
                }
            }
        }
        assertEquals(2, vectors.size());
        for (float[] v : vectors) {
            assertArrayEquals(extracted.getFactEmbedding(), v);
        }
        assertEquals(0, s.embedder.createCalls);
    }

    @Test
    void resolveExtractedEdgeExtractsTimestampsForUntaggedPairwise() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS,
                "{\"valid_at\": \"2024-05-01T00:00:00Z\", \"invalid_at\": null}");
        EntityEdge extracted = edge("source_uuid", "target_uuid", "Alice knows Bob.").name("KNOWS")
                .episodes("episode_1").build();
        EpisodicNode episode = episode("episode_uuid", "Alice knows Bob.",
                OffsetDateTime.of(2024, 6, 1, 12, 0, 0, 0, ZoneOffset.ofHours(2)));

        resolveOne(s.clients, extracted, list(), list(), episode, null);

        List<LlmCall> calls = s.llm.callsFor(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS);
        assertEquals(1, calls.size());
        assertTrue(calls.get(0).text().contains("<FACT>\nAlice knows Bob.\n</FACT>"));
        assertTrue(calls.get(0).text().contains("<REFERENCE TIME>\n2024-06-01T10:00:00+00:00\n</REFERENCE TIME>"));
        assertEquals(ModelSize.SMALL, calls.get(0).modelSize);
        assertEquals(OffsetDateTime.of(2024, 5, 1, 0, 0, 0, 0, ZoneOffset.UTC), extracted.getValidAt());
    }

    @Test
    void extractEdgeTimestampsPrefersEdgeReferenceTime() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS,
                "{\"valid_at\": \"2024-01-02T00:00:00Z\", \"invalid_at\": null}");
        EntityEdge edge = edge("source_uuid", "target_uuid", "Alice knows Bob.").name("KNOWS").build();
        edge.setReferenceTime(OffsetDateTime.of(2024, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        EpisodicNode episode = episode("episode_uuid", edge.getFact(),
                OffsetDateTime.of(2024, 2, 1, 0, 0, 0, 0, ZoneOffset.UTC));

        EdgeOperations.extractEdgeTimestamps(s.clients, edge, episode, CancellationToken.NONE);

        assertEquals(1, s.llm.calls.size());
        assertTrue(s.llm.calls.get(0).text().contains(
                "<REFERENCE TIME>\n2024-01-01T00:00:00+00:00\n</REFERENCE TIME>"));
        assertEquals(OffsetDateTime.of(2024, 1, 2, 0, 0, 0, 0, ZoneOffset.UTC), edge.getValidAt());
        assertNull(edge.getInvalidAt());
    }

    @Test
    void extractEdgeTimestampsSkipsDatedEdgesAndSwallowsFailures() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EntityEdge dated = edge("a", "b", "fact").validAt(OffsetDateTime.now(ZoneOffset.UTC)).build();
        EdgeOperations.extractEdgeTimestamps(s.clients, dated, episode(), CancellationToken.NONE);
        assertTrue(s.llm.calls.isEmpty());

        s.llm.on(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, call -> {
            throw new IllegalStateException("boom");
        });
        EntityEdge undated = edge("a", "b", "fact").build();
        EdgeOperations.extractEdgeTimestamps(s.clients, undated, episode(), CancellationToken.NONE);
        assertEquals(1, s.llm.calls.size());
        assertNull(undated.getValidAt());
    }

    @Test
    void extractEdgeTimestampsDoesNotSwallowAModelCallRefusal() {
        // The base LLMClient asks the gate; the usual fake overrides generateResponse and would not.
        MockLLMClient llm = new MockLLMClient();
        llm.enqueue("{\"valid_at\": null, \"invalid_at\": null}");
        GraphitiClients clients = EdgeTestData.clients().clients.toBuilder().llmClient(llm).build();
        GraphitiCallContext context = GraphitiCallContext.builder("add_episode")
                .modelCallGate((call, token) -> false).build();

        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(context)) {
            assertThrows(ModelCallRefusedException.class, () -> EdgeOperations.extractEdgeTimestamps(clients,
                    edge("a", "b", "fact").build(), episode(), CancellationToken.NONE));
        }
        assertTrue(llm.getCalls().isEmpty());
    }

    @Test
    void resolveExtractedEdgesInvalidatesContradictedFactsAndRecordsWhoDidIt() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        EntityEdge old = edge("alice", "acme", "Alice works at Acme").uuid("old").validAt(now.minusDays(30)).build();
        s.driver.edgeSearchOverride = f -> f.getEdgeSourceNodeUuids() == null ? list(old) : list();
        s.llm.respond(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, "{\"duplicate_facts\": [], \"contradicted_facts\": [0]}");
        EntityEdge extracted = edge("alice", "beta", "Alice works at BetaCorp").validAt(now).build();
        Map<String, List<String>> invalidatedBy = new HashMap<>();

        EdgeOperations.ResolvedEdges result = EdgeOperations.resolveExtractedEdges(s.clients, list(extracted),
                episode(), Arrays.asList(node("alice", "Alice"), node("beta", "BetaCorp")), NO_TYPES, EMPTY_MAP,
                null, false, invalidatedBy, CancellationToken.NONE);

        assertEquals(1, result.getResolvedEdges().size());
        assertSame(extracted, result.getResolvedEdges().get(0));
        assertEquals(result.getResolvedEdges(), result.getNewEdges());
        assertEquals(1, result.getInvalidatedEdges().size());
        EntityEdge closed = result.getInvalidatedEdges().get(0);
        assertSame(old, closed);
        assertEquals(now, closed.getInvalidAt());
        assertNotNull(closed.getExpiredAt());
        assertNotNull(closed.getFactEmbedding());
        assertEquals(Collections.singletonList(extracted.getUuid()), invalidatedBy.get("old"));
    }

    @Test
    void resolveExtractedEdgesLoadsMissingEndpointsFromTheEdgeGroup() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        s.driver.entityNodeOps().save(node("person", "Pat", "Person"));
        s.driver.entityNodeOps().save(node("domain", "Math", "Domain"));
        EntityEdge edge = edge("person", "domain", "Pat works in math").name("WORKS_IN").build();

        EdgeOperations.ResolvedEdges result = resolveAll(s.clients, list(edge), episode(), Collections.emptyList(),
                SIGNATURE_EDGE_TYPES, SIGNATURE_EDGE_TYPE_MAP, true);

        // The stored endpoints' labels match WORKS_IN's signature, so the edge is kept.
        assertEquals(1, result.getResolvedEdges().size());
        assertEquals("WORKS_IN", result.getResolvedEdges().get(0).getName());
    }

    private static List<List<String>> pairs(List<EpisodicEdge> edges) {
        return edges.stream().map(e -> Arrays.asList(e.getSourceNodeUuid(), e.getTargetNodeUuid()))
                .collect(Collectors.toList());
    }

    @Test
    void buildEpisodicEdgesLinksEachNodeToItsEpisodes() {
        OffsetDateTime created = OffsetDateTime.now(ZoneOffset.UTC);
        EntityNode a = node("a", "A");
        EntityNode b = node("b", "B");

        List<EpisodicEdge> all = EdgeOperations.buildEpisodicEdges(Arrays.asList(a, b), Arrays.asList("e0", "e1"),
                created, null);
        assertEquals(Arrays.asList(Arrays.asList("e0", "a"), Arrays.asList("e1", "a"), Arrays.asList("e0", "b"),
                Arrays.asList("e1", "b")), pairs(all));
        for (EpisodicEdge e : all) {
            assertEquals("group_1", e.getGroupId());
            assertEquals(created, e.getCreatedAt());
        }

        List<EpisodicEdge> mapped = EdgeOperations.buildEpisodicEdges(Arrays.asList(a, b), Arrays.asList("e0", "e1"),
                created, Collections.singletonMap("a", Arrays.asList(1, 5, -1)));
        assertEquals(Arrays.asList(Arrays.asList("e1", "a"), Arrays.asList("e0", "b"), Arrays.asList("e1", "b")),
                pairs(mapped));

        List<EpisodicEdge> single = EdgeOperations.buildEpisodicEdges(Collections.singletonList(a), "e9", created);
        assertEquals(Arrays.asList("e9", "a"), pairs(single).get(0));
    }

    @Test
    void buildCommunityEdgesLinksCommunityToEachMember() {
        CommunityNode community = new CommunityNode("c", "cg");
        OffsetDateTime created = OffsetDateTime.now(ZoneOffset.UTC);

        List<CommunityEdge> edges = EdgeOperations.buildCommunityEdges(Arrays.asList(node("a", "A"), node("b", "B")),
                community, created);

        assertEquals(Arrays.asList(Arrays.asList(community.getUuid(), "a", "cg"),
                Arrays.asList(community.getUuid(), "b", "cg")),
                edges.stream().map(e -> Arrays.asList(e.getSourceNodeUuid(), e.getTargetNodeUuid(), e.getGroupId()))
                        .collect(Collectors.toList()));
    }

    @Test
    void filterExistingDuplicateOfEdgesDropsPairsAlreadyMarked() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EntityNode a = node("a", "A");
        EntityNode b = node("b", "B");
        EntityNode c = node("c", "C");
        for (EntityNode n : Arrays.asList(a, b, c)) {
            s.driver.entityNodeOps().save(n);
        }
        s.driver.entityEdgeOps().save(edge("a", "b", "A is a duplicate of B").name("IS_DUPLICATE_OF").build());
        s.driver.entityEdgeOps().save(edge("c", "a", "C relates to A").name("RELATES_TO").build());

        List<NodePair> remaining = EdgeOperations.filterExistingDuplicateOfEdges(s.driver,
                Arrays.asList(new NodePair(a, b), new NodePair(c, a), new NodePair(b, a)));

        assertEquals(Arrays.asList(Arrays.asList("c", "a"), Arrays.asList("b", "a")), remaining.stream()
                .map(p -> Arrays.asList(p.getExtracted().getUuid(), p.getResolved().getUuid()))
                .collect(Collectors.toList()));
        assertTrue(EdgeOperations.filterExistingDuplicateOfEdges(s.driver, Collections.emptyList()).isEmpty());
    }
}
