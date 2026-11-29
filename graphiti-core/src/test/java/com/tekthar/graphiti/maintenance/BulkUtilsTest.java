// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_bulk_utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.EdgeTestData.EMPTY_MAP;
import static com.tekthar.graphiti.maintenance.EdgeTestData.NO_TIMESTAMPS;
import static com.tekthar.graphiti.maintenance.EdgeTestData.NO_TYPES;
import static com.tekthar.graphiti.maintenance.EdgeTestData.edge;
import static com.tekthar.graphiti.maintenance.EdgeTestData.map;
import static com.tekthar.graphiti.maintenance.EdgeTestData.types;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.PromptNames;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class BulkUtilsTest {
    private static final List<EpisodicNode> NO_EPISODES = Collections.emptyList();

    private static EpisodicNode makeEpisode(String suffix) {
        return makeEpisode(suffix, "group", null);
    }

    private static EpisodicNode makeEpisode(String suffix, String groupId, OffsetDateTime validAt) {
        return new EpisodicNode("episode-" + suffix, groupId, EpisodeType.MESSAGE, "test", "content",
                validAt != null ? validAt : OffsetDateTime.now(ZoneOffset.UTC));
    }

    private static EntityNode makeNode(String name) {
        return makeNode(name, UUID.randomUUID().toString());
    }

    private static EntityNode makeNode(String name, String uuid) {
        EntityNode node = new EntityNode(name, "group");
        node.setUuid(uuid);
        node.setLabels(Collections.singletonList("Entity"));
        return node;
    }

    private static BulkUtils.EpisodeTuple tuple(EpisodicNode episode) {
        return new BulkUtils.EpisodeTuple(episode, NO_EPISODES);
    }

    private interface Resolve {
        NodeOperations.ResolvedNodes apply(List<EntityNode> nodes);
    }

    private static BulkUtils.ExtractedNodesResolver resolver(Resolve resolve, List<List<EntityNode>> calls) {
        return (clients, nodes, episode, previous, types, token) -> {
            synchronized (resolve) {
                if (calls != null) {
                    calls.add(nodes);
                }
            }
            return resolve.apply(nodes);
        };
    }

    private static NodeOperations.ResolvedNodes resolved(List<EntityNode> nodes, Map<String, String> map,
            List<NodePair> duplicates) {
        return new NodeOperations.ResolvedNodes(nodes, map, duplicates);
    }

    private static Map<String, String> m(String key, String value) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }

    private static List<List<EntityNode>> lists(List<EntityNode>... lists) {
        return Arrays.asList(lists);
    }

    // dedupe_nodes_bulk

    @Test
    @SuppressWarnings("unchecked")
    void dedupeNodesBulkReusesCanonicalNodes() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EpisodicNode episodeOne = makeEpisode("1");
        EpisodicNode episodeTwo = makeEpisode("2");
        EntityNode extractedOne = makeNode("Alice Smith");
        EntityNode extractedTwo = makeNode("Alice Smith");
        EntityNode canonical = extractedOne;

        BulkUtils.ExtractedNodesResolver r = resolver(nodes -> {
            if (nodes.equals(Collections.singletonList(extractedOne))) {
                return resolved(Collections.singletonList(canonical), m(canonical.getUuid(), canonical.getUuid()),
                        Collections.emptyList());
            }
            assertEquals(Collections.singletonList(extractedTwo), nodes);
            return resolved(Collections.singletonList(canonical), m(extractedTwo.getUuid(), canonical.getUuid()),
                    Collections.singletonList(new NodePair(extractedTwo, canonical)));
        }, null);

        BulkUtils.DedupedNodes result = BulkUtils.dedupeNodesBulk(s.clients,
                lists(Collections.singletonList(extractedOne), Collections.singletonList(extractedTwo)),
                Arrays.asList(tuple(episodeOne), tuple(episodeTwo)), null, r, CancellationToken.NONE);

        assertEquals(Collections.singletonList(canonical), result.getNodesByEpisode().get(episodeOne.getUuid()));
        assertEquals(Collections.singletonList(canonical), result.getNodesByEpisode().get(episodeTwo.getUuid()));
        assertEquals(canonical.getUuid(), result.getUuidMap().get(extractedTwo.getUuid()));
    }

    @Test
    void dedupeNodesBulkHandlesAnEmptyBatch() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        List<List<EntityNode>> calls = new ArrayList<>();

        BulkUtils.DedupedNodes result = BulkUtils.dedupeNodesBulk(s.clients, new ArrayList<>(), new ArrayList<>(),
                null, resolver(nodes -> {
                    throw new IllegalStateException();
                }, calls), CancellationToken.NONE);

        assertTrue(result.getNodesByEpisode().isEmpty());
        assertTrue(result.getUuidMap().isEmpty());
        assertTrue(calls.isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void dedupeNodesBulkSingleEpisode() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EpisodicNode episode = makeEpisode("solo");
        EntityNode extracted = makeNode("Solo");
        List<List<EntityNode>> calls = new ArrayList<>();

        BulkUtils.DedupedNodes result = BulkUtils.dedupeNodesBulk(s.clients,
                lists(Collections.singletonList(extracted)), Collections.singletonList(tuple(episode)), null,
                resolver(nodes -> resolved(Collections.singletonList(extracted),
                        m(extracted.getUuid(), extracted.getUuid()), Collections.emptyList()), calls),
                CancellationToken.NONE);

        assertEquals(Collections.singletonList(episode.getUuid()),
                new ArrayList<>(result.getNodesByEpisode().keySet()));
        assertEquals(Collections.singletonList(extracted), result.getNodesByEpisode().get(episode.getUuid()));
        assertEquals(m(extracted.getUuid(), extracted.getUuid()), result.getUuidMap());
        assertEquals(1, calls.size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void dedupeNodesBulkUuidMapRespectsDirection() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EpisodicNode episodeOne = makeEpisode("one");
        EpisodicNode episodeTwo = makeEpisode("two");
        EntityNode extractedOne = makeNode("Edge Case", "b-uuid");
        EntityNode extractedTwo = makeNode("Edge Case", "a-uuid");
        EntityNode canonical = extractedOne;
        EntityNode alias = extractedTwo;

        BulkUtils.ExtractedNodesResolver r = resolver(nodes -> {
            if (nodes.equals(Collections.singletonList(extractedOne))) {
                return resolved(Collections.singletonList(canonical), m(canonical.getUuid(), canonical.getUuid()),
                        Collections.emptyList());
            }
            assertEquals(Collections.singletonList(extractedTwo), nodes);
            return resolved(Collections.singletonList(canonical), m(alias.getUuid(), canonical.getUuid()),
                    Collections.singletonList(new NodePair(alias, canonical)));
        }, null);

        BulkUtils.DedupedNodes result = BulkUtils.dedupeNodesBulk(s.clients,
                lists(Collections.singletonList(extractedOne), Collections.singletonList(extractedTwo)),
                Arrays.asList(tuple(episodeOne), tuple(episodeTwo)), null, r, CancellationToken.NONE);

        assertEquals(Collections.singletonList(canonical), result.getNodesByEpisode().get(episodeOne.getUuid()));
        assertEquals(Collections.singletonList(canonical), result.getNodesByEpisode().get(episodeTwo.getUuid()));
        assertEquals(canonical.getUuid(), result.getUuidMap().get(alias.getUuid()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void dedupeNodesBulkMissingCanonicalFallsBack() {
        ListLogger logger = new ListLogger();
        GraphitiClients clients = EdgeTestData.clients().clients.toBuilder().logger(logger.logger).build();
        EpisodicNode episode = makeEpisode("missing");
        EntityNode extracted = makeNode("Fallback");

        BulkUtils.DedupedNodes result = BulkUtils.dedupeNodesBulk(clients,
                lists(Collections.singletonList(extracted)), Collections.singletonList(tuple(episode)), null,
                resolver(nodes -> resolved(Collections.singletonList(extracted),
                        m(extracted.getUuid(), "missing-canonical"), Collections.emptyList()), null),
                CancellationToken.NONE);

        assertEquals(Collections.singletonList(extracted), result.getNodesByEpisode().get(episode.getUuid()));
        assertEquals("missing-canonical", result.getUuidMap().get(extracted.getUuid()));
        assertTrue(logger.any(null, "Canonical node missing"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void dedupeNodesBulkMergesExactNameDuplicatesAcrossEpisodes() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EpisodicNode episodeOne = makeEpisode("1");
        EpisodicNode episodeTwo = makeEpisode("2");
        EntityNode first = makeNode("Acme Robotics International");
        EntityNode second = makeNode("Acme Robotics International Ltd");
        EntityNode third = makeNode("acme robotics international");

        BulkUtils.DedupedNodes result = BulkUtils.dedupeNodesBulk(s.clients,
                lists(Collections.singletonList(first), Arrays.asList(second, third)),
                Arrays.asList(tuple(episodeOne), tuple(episodeTwo)), null, resolver(nodes -> {
                    Map<String, String> identity = new LinkedHashMap<>();
                    for (EntityNode n : nodes) {
                        identity.put(n.getUuid(), n.getUuid());
                    }
                    return resolved(nodes, identity, Collections.emptyList());
                }, null), CancellationToken.NONE);

        // The exact (normalised) name match collapses onto the first node.
        assertEquals(first.getUuid(), result.getUuidMap().get(third.getUuid()));
        assertEquals(Collections.singletonList(first), result.getNodesByEpisode().get(episodeOne.getUuid()));
        assertTrue(result.getNodesByEpisode().get(episodeTwo.getUuid()).contains(first));
    }

    // dedupe_edges_bulk

    private static void setEmbeddings(List<EntityEdge> edges, CancellationToken token) {
        for (EntityEdge e : edges) {
            e.setFactEmbedding(new float[] {0.1f, 0.2f, 0.3f});
        }
    }

    private static EdgeOperations.ResolvedEdge resolvedEdge(EntityEdge edge, List<EntityEdge> duplicates) {
        return new EdgeOperations.ResolvedEdge(edge, new ArrayList<>(), duplicates);
    }

    @Test
    void dedupeEdgesBulkDeduplicatesWithinAnEpisode() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        List<Map.Entry<String, List<String>>> comparisons = Collections.synchronizedList(new ArrayList<>());
        BulkUtils.ExtractedEdgeResolver r = (c, extracted, related, existing, episode, types, token) -> {
            comparisons.add(new java.util.AbstractMap.SimpleImmutableEntry<>(extracted.getUuid(),
                    related.stream().map(EntityEdge::getUuid).collect(Collectors.toList())));
            for (EntityEdge candidate : related) {
                if (!candidate.getUuid().equals(extracted.getUuid())
                        && candidate.getSourceNodeUuid().equals(extracted.getSourceNodeUuid())
                        && candidate.getTargetNodeUuid().equals(extracted.getTargetNodeUuid())
                        && candidate.getFact().trim().equalsIgnoreCase(extracted.getFact().trim())) {
                    return resolvedEdge(candidate, Collections.singletonList(candidate));
                }
            }
            return resolvedEdge(extracted, new ArrayList<>());
        };

        EpisodicNode episode = makeEpisode("1");
        List<EntityEdge> edges = IntStream.range(0, 3)
                .mapToObj(i -> edge("source-uuid", "target-uuid", "assistant recommends yoga poses")
                        .name("recommends").group("group").episodes(episode.getUuid()).build())
                .collect(Collectors.toList());

        Map<String, List<EntityEdge>> edgesByEpisode = BulkUtils.dedupeEdgesBulk(s.clients,
                Collections.singletonList(edges), Collections.singletonList(tuple(episode)), NO_TYPES,
                BulkUtilsTest::setEmbeddings, r, CancellationToken.NONE);

        assertEquals(3, comparisons.size());
        for (Map.Entry<String, List<String>> c : comparisons) {
            assertTrue(c.getValue().size() >= 2);
            assertFalse(c.getValue().contains(c.getKey()));
        }

        // All three collapse onto the smallest id.
        String smallest = edges.stream().map(EntityEdge::getUuid).min(String::compareTo).get();
        for (EntityEdge e : edgesByEpisode.get(episode.getUuid())) {
            assertEquals(smallest, e.getUuid());
        }
    }

    @Test
    void dedupeEdgesBulkMergesEpisodeProvenanceForDuplicates() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EpisodicNode episodeOne = makeEpisode("1");
        EpisodicNode episodeTwo = makeEpisode("2");
        BulkUtils.ExtractedEdgeResolver r = (c, extracted, related, existing, episode, types, token) ->
                resolvedEdge(extracted, related.stream()
                        .filter(x -> !x.getUuid().equals(extracted.getUuid()) && x.getFact().equals(extracted.getFact()))
                        .collect(Collectors.toList()));

        EntityEdge edgeOne = edge("assistant", "yoga", "Assistant recommends yoga").name("recommends").group("group")
                .uuid("edge-a").episodes(episodeOne.getUuid()).build();
        EntityEdge edgeTwo = edge("assistant", "yoga", "Assistant recommends yoga").name("recommends").group("group")
                .uuid("edge-b").episodes(episodeTwo.getUuid()).build();

        Map<String, List<EntityEdge>> edgesByEpisode = BulkUtils.dedupeEdgesBulk(s.clients,
                Arrays.asList(Collections.singletonList(edgeOne), Collections.singletonList(edgeTwo)),
                Arrays.asList(tuple(episodeOne), tuple(episodeTwo)), NO_TYPES, BulkUtilsTest::setEmbeddings, r,
                CancellationToken.NONE);

        EntityEdge canonicalOne = edgesByEpisode.get(episodeOne.getUuid()).get(0);
        EntityEdge canonicalTwo = edgesByEpisode.get(episodeTwo.getUuid()).get(0);
        assertSame(canonicalOne, canonicalTwo);
        assertEquals("edge-a", canonicalOne.getUuid());
        assertEquals(Arrays.asList(episodeOne.getUuid(), episodeTwo.getUuid()), canonicalOne.getEpisodes());
    }

    @Test
    void dedupeEdgesBulkTakesCandidatesOnlyBetweenTheSameEndpointsByWordsOrSimilarity() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        EpisodicNode episode = makeEpisode("1");
        Map<String, List<String>> related = Collections.synchronizedMap(new LinkedHashMap<>());
        BulkUtils.ExtractedEdgeResolver r = (c, extracted, candidates, existing, ep, types, token) -> {
            assertSame(candidates, existing);
            related.put(extracted.getFact(),
                    candidates.stream().map(EntityEdge::getFact).collect(Collectors.toList()));
            return resolvedEdge(extracted, new ArrayList<>());
        };

        EntityEdge sharesAWord = edge("a", "b", "Alice LIKES tea").build();
        EntityEdge sameWordOtherCase = edge("a", "b", "alice drinks coffee").build();
        EntityEdge noOverlap = edge("a", "b", "Unrelated statement").build();
        EntityEdge otherPair = edge("b", "a", "Alice likes tea").build();
        BulkUtils.EdgeEmbedder embed = (edges, token) -> {
            for (EntityEdge e : edges) {
                // Orthogonal vectors: only word overlap can make a candidate.
                e.setFactEmbedding(e == noOverlap ? new float[] {1f, 0f} : new float[] {0f, 1f});
            }
        };

        BulkUtils.dedupeEdgesBulk(s.clients,
                Collections.singletonList(Arrays.asList(sharesAWord, sameWordOtherCase, noOverlap, otherPair)),
                Collections.singletonList(tuple(episode)), NO_TYPES, embed, r, CancellationToken.NONE);

        assertEquals(Collections.singletonList("alice drinks coffee"), related.get("Alice LIKES tea"));
        assertEquals(Collections.singletonList("Alice LIKES tea"), related.get("alice drinks coffee"));
        assertTrue(related.get("Unrelated statement").isEmpty());
        assertTrue(related.get("Alice likes tea").isEmpty());
    }

    @Test
    void dedupeEdgesBulkUsesTheEmbedderAndTheResolveEdgePrompt() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, "{\"duplicate_facts\": [0], \"contradicted_facts\": []}");
        s.llm.respond(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, NO_TIMESTAMPS);
        EpisodicNode episodeOne = makeEpisode("1");
        EpisodicNode episodeTwo = makeEpisode("2");
        EntityEdge edgeOne = edge("a", "b", "Alice works at Acme").uuid("edge-1").episodes(episodeOne.getUuid())
                .build();
        EntityEdge edgeTwo = edge("a", "b", "Alice is employed at Acme").uuid("edge-2").episodes(episodeTwo.getUuid())
                .build();

        Map<String, List<EntityEdge>> edgesByEpisode = BulkUtils.dedupeEdgesBulk(s.clients,
                Arrays.asList(Collections.singletonList(edgeOne), Collections.singletonList(edgeTwo)),
                Arrays.asList(tuple(episodeOne), tuple(episodeTwo)), new ArrayList<>(), NO_TYPES, EMPTY_MAP,
                CancellationToken.NONE);

        assertEquals(2, s.embedder.batchCalls);
        assertNotNull(edgeOne.getFactEmbedding());
        assertEquals(2, s.llm.callsFor(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE).size());
        assertSame(edgeOne, edgesByEpisode.get(episodeTwo.getUuid()).get(0));
        assertEquals(Arrays.asList(episodeOne.getUuid(), episodeTwo.getUuid()), edgeOne.getEpisodes());
    }

    @Test
    void dedupeEdgesBulkKeepsVerbatimRepeatsApartAsUpstream() {
        // resolve_extracted_edge's verbatim fast path returns the matching fact but no duplicates, so upstream's
        // batch dedupe records no pair: both facts stay, each gaining the other's episode.
        EdgeTestData.Setup s = EdgeTestData.clients();
        EpisodicNode episodeOne = makeEpisode("1");
        EpisodicNode episodeTwo = makeEpisode("2");
        EntityEdge edgeOne = edge("a", "b", "Alice works at Acme").uuid("edge-1").episodes(episodeOne.getUuid())
                .build();
        EntityEdge edgeTwo = edge("a", "b", "Alice works at Acme").uuid("edge-2").episodes(episodeTwo.getUuid())
                .build();

        Map<String, List<EntityEdge>> edgesByEpisode = BulkUtils.dedupeEdgesBulk(s.clients,
                Arrays.asList(Collections.singletonList(edgeOne), Collections.singletonList(edgeTwo)),
                Arrays.asList(tuple(episodeOne), tuple(episodeTwo)), new ArrayList<>(), NO_TYPES, EMPTY_MAP,
                CancellationToken.NONE);

        assertTrue(s.llm.calls.isEmpty());
        assertSame(edgeOne, edgesByEpisode.get(episodeOne.getUuid()).get(0));
        assertSame(edgeTwo, edgesByEpisode.get(episodeTwo.getUuid()).get(0));
        assertEquals(Arrays.asList(episodeOne.getUuid(), episodeTwo.getUuid()), edgeOne.getEpisodes());
        assertEquals(Arrays.asList(episodeTwo.getUuid(), episodeOne.getUuid()), edgeTwo.getEpisodes());
    }

    // extract_nodes_and_edges_bulk

    private static final String EMPTY_COMBINED = "{\"extracted_entities\": [], \"edges\": []}";

    @JsonClassDescription("Knows another person.")
    static final class Knows {
    }

    private static BulkUtils.ExtractedBulk extractBulk(GraphitiClients clients, List<BulkUtils.EpisodeTuple> tuples,
            Map<EdgeTypeSignature, List<String>> edgeTypeMap, Map<String, Class<?>> edgeTypes, String instructions,
            boolean combined, boolean strict) {
        return BulkUtils.extractNodesAndEdgesBulk(clients, tuples, edgeTypeMap, null, null, edgeTypes, instructions,
                combined, strict, CancellationToken.NONE);
    }

    @Test
    void extractNodesAndEdgesBulkPassesCustomInstructionsToCombinedExtraction() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE, EMPTY_COMBINED);
        String instructions = "Focus on extracting person entities and their relationships.";

        extractBulk(s.clients, Collections.singletonList(tuple(makeEpisode("1"))), EMPTY_MAP, null, instructions,
                true, false);

        List<LlmCall> calls = s.llm.callsFor(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE);
        assertEquals(1, calls.size());
        assertTrue(calls.get(0).text().contains(instructions));
    }

    @Test
    void extractNodesAndEdgesBulkPassesTheEdgeOntologyToCombinedExtraction() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE, EMPTY_COMBINED);
        String instructions = "Extract only professional relationships between people.";

        extractBulk(s.clients, Collections.singletonList(tuple(makeEpisode("1"))), map("Entity", "Entity", "knows"),
                types("knows", Knows.class), instructions, true, true);

        List<LlmCall> calls = s.llm.callsFor(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE);
        assertEquals(1, calls.size());
        String text = calls.get(0).text();
        assertTrue(text.contains(instructions));
        assertTrue(text.contains("\"fact_type_name\": \"knows\""));
        assertTrue(text.contains("Knows another person."));
        assertTrue(text.contains("If a relationship does not match any FACT TYPE, skip it"));
    }

    @Test
    void extractNodesAndEdgesBulkPassesCustomInstructionsToExtractNodes() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, "{\"extracted_entities\": []}");
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, "{\"edges\": []}");
        String instructions = "Focus on extracting person entities and their relationships.";

        extractBulk(s.clients, Collections.singletonList(tuple(makeEpisode("1"))), EMPTY_MAP, null, instructions,
                false, false);

        List<LlmCall> calls = s.llm.callsFor(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE);
        assertEquals(1, calls.size());
        assertTrue(calls.get(0).text().contains(instructions));
        assertTrue(s.llm.callsFor(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE).isEmpty());
    }

    @Test
    void extractNodesAndEdgesBulkPassesCustomInstructionsToExtractEdges() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE,
                "{\"extracted_entities\": [{\"name\": \"Test\", \"entity_type_id\": 0}]}");
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, "{\"edges\": []}");
        String instructions = "Extract only professional relationships between people.";

        BulkUtils.ExtractedBulk result = extractBulk(s.clients, Collections.singletonList(tuple(makeEpisode("1"))),
                map("Entity", "Entity", "knows"), types("knows", Knows.class), instructions, false, false);

        List<LlmCall> calls = s.llm.callsFor(PromptNames.EXTRACT_EDGES_EDGE);
        assertEquals(1, calls.size());
        String text = calls.get(0).text();
        assertTrue(text.contains(instructions));
        assertTrue(text.contains("\"fact_type_name\": \"knows\""));
        assertTrue(text.contains("\"name\": \"Test\""));
        assertEquals(1, result.getNodes().size());
        assertEquals(1, result.getNodes().get(0).size());
        assertEquals("Test", result.getNodes().get(0).get(0).getName());
        assertEquals(1, result.getEdges().size());
        assertTrue(result.getEdges().get(0).isEmpty());
    }

    @Test
    void extractNodesAndEdgesBulkDefaultsToCombinedExtraction() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE, EMPTY_COMBINED);

        extractBulk(s.clients, Collections.singletonList(tuple(makeEpisode("1"))), EMPTY_MAP, null, null, true,
                false);

        List<LlmCall> calls = s.llm.callsFor(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE);
        assertEquals(1, calls.size());
        assertFalse(calls.get(0).text().contains("<CUSTOM INSTRUCTIONS>"));
    }

    @Test
    void extractNodesAndEdgesBulkPassesCustomInstructionsForEveryEpisode() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE, EMPTY_COMBINED);
        String instructions = "Extract entities related to financial transactions.";

        BulkUtils.ExtractedBulk result = extractBulk(s.clients, Arrays.asList(tuple(makeEpisode("1")),
                tuple(makeEpisode("2")), tuple(makeEpisode("3"))), EMPTY_MAP, null, instructions, true, false);

        List<LlmCall> calls = s.llm.callsFor(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE);
        assertEquals(3, calls.size());
        for (LlmCall call : calls) {
            assertTrue(call.text().contains(instructions));
        }
        assertEquals(3, result.getNodes().size());
        assertEquals(3, result.getEdges().size());
    }

    @Test
    void extractNodesAndEdgesBulkSeparateAppendsMaterializedEndpointsAsUpstream() {
        EdgeTestData.Setup s = EdgeTestData.clients();
        s.llm.respond(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE,
                "{\"extracted_entities\": [{\"name\": \"Alice\", \"entity_type_id\": 0}]}");
        s.llm.respond(PromptNames.EXTRACT_EDGES_EDGE, "{\"edges\": [{\"source_entity_name\": \"Alice\", "
                + "\"target_entity_name\": \"Acme\", \"relation_type\": \"WORKS_AT\", \"fact\": \"Alice works at Acme.\","
                + " \"valid_at\": null, \"invalid_at\": null}]}");

        BulkUtils.ExtractedBulk result = extractBulk(s.clients, Collections.singletonList(tuple(makeEpisode("1"))),
                EMPTY_MAP, null, null, false, false);

        // extract_edges adds "Acme" to the node list and the bulk function adds it once more, as upstream.
        assertEquals(1, result.getNodes().size());
        assertEquals(Arrays.asList("Alice", "Acme", "Acme"),
                result.getNodes().get(0).stream().map(EntityNode::getName).collect(Collectors.toList()));
        assertEquals(1, result.getEdges().get(0).size());
    }

    // retrieve_previous_episodes_bulk

    @Test
    void retrievePreviousEpisodesBulkReturnsEachEpisodesWindowInItsGroup() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        OffsetDateTime t0 = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        List<EpisodicNode> saved = IntStream.range(0, 5)
                .mapToObj(i -> makeEpisode("saved-" + i, i % 2 == 0 ? "g1" : "g2", t0.plusHours(i)))
                .collect(Collectors.toList());
        driver.addNodesAndEdgesBulk(saved, Collections.emptyList(), Collections.emptyList(), Collections.emptyList());

        EpisodicNode late = makeEpisode("late", "g1", t0.plusDays(1));
        EpisodicNode early = makeEpisode("early", "g2", t0.plusMinutes(30));

        List<BulkUtils.EpisodeTuple> result = BulkUtils.retrievePreviousEpisodesBulk(driver,
                Arrays.asList(late, early), null, CancellationToken.NONE);

        assertSame(late, result.get(0).getEpisode());
        assertEquals(Arrays.asList("episode-saved-0", "episode-saved-2", "episode-saved-4"), result.get(0)
                .getPreviousEpisodes().stream().map(EpisodicNode::getName).collect(Collectors.toList()));
        assertSame(early, result.get(1).getEpisode());
        assertTrue(result.get(1).getPreviousEpisodes().isEmpty());
    }
}
