// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/test_graphiti_mock.py (test_add_bulk) (Graphiti v0.31.2), by way of graphiti-net's
// tests/GraphitiNet.Core.Tests/Graphiti/AddEpisodeBulkTests.cs; the addEpisodeBulk tests are graphiti-net additions.

package com.tekthar.graphiti;

import static com.tekthar.graphiti.GraphitiFixture.await;
import static com.tekthar.graphiti.GraphitiFixture.list;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.maintenance.BulkUtils;
import com.tekthar.graphiti.maintenance.FakeEmbedder;
import com.tekthar.graphiti.maintenance.FakeLlmClient;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.SagaNode;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.utils.DateTimeUtils;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AddEpisodeBulkTest {
    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 1, 10, 9, 0, 0, 0, ZoneOffset.UTC);
    private static final List<String> ALICE_FACTS = list("Alice works at Acme.", "Alice works at Acme today.");
    private static final Pattern WORKS_AT = Pattern.compile("([A-Z][a-z]+) works at ([A-Z][a-z]+)[^.]*\\.");
    private static final Pattern FACT_KEY = Pattern.compile("\"fact\":");

    private static final class WorksAt {
        final String person;
        final String org;
        final String fact;

        WorksAt(Matcher m) {
            person = m.group(1);
            org = m.group(2);
            fact = m.group();
        }
    }

    private static List<WorksAt> worksAt(String text) {
        List<WorksAt> result = new ArrayList<>();
        Matcher m = WORKS_AT.matcher(current(text));
        while (m.find()) {
            result.add(new WorksAt(m));
        }
        return result;
    }

    // The CURRENT MESSAGES / CURRENT MESSAGE section of a prompt.
    private static String current(String text) {
        int start = Math.max(text.lastIndexOf("<CURRENT MESSAGE"), text.lastIndexOf("<CURRENT_MESSAGE"));
        return start < 0 ? text : text.substring(start);
    }

    private static List<Map<String, Object>> entities(List<WorksAt> facts) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        for (WorksAt f : facts) {
            names.add(f.person);
            names.add(f.org);
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (String name : names) {
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("name", name);
            entity.put("entity_type_id", 0);
            result.add(entity);
        }
        return result;
    }

    private static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    /**
     * An LLM that reads "X works at Y ..." sentences: each is an entity pair and a WORKS_AT fact (the sentence).
     * Duplicate checks say the first candidate is a duplicate.
     */
    private static FakeLlmClient worksAtLlm() {
        FakeLlmClient llm = new FakeLlmClient();
        llm.on(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE, call -> {
            List<WorksAt> facts = worksAt(call.text());
            List<Map<String, Object>> edges = new ArrayList<>();
            for (WorksAt f : facts) {
                edges.add(map("source_entity_name", f.person, "target_entity_name", f.org, "relation_type",
                        "WORKS_AT", "fact", f.fact, "episode_indices", list(0)));
            }
            return map("extracted_entities", entities(facts), "edges", edges);
        });
        llm.on(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE,
                call -> map("extracted_entities", entities(worksAt(call.text()))));
        llm.on(PromptNames.EXTRACT_EDGES_EDGE, call -> {
            List<Map<String, Object>> edges = new ArrayList<>();
            for (WorksAt f : worksAt(call.text())) {
                edges.add(map("source_entity_name", f.person, "target_entity_name", f.org, "relation_type",
                        "WORKS_AT", "fact", f.fact, "valid_at", null, "invalid_at", null));
            }
            return map("edges", edges);
        });
        llm.on(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS_BATCH, call -> {
            String last = call.messages.get(call.messages.size() - 1).getContent();
            Matcher m = FACT_KEY.matcher(last);
            int count = 0;
            while (m.find()) {
                count++;
            }
            List<Map<String, Object>> timestamps = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                timestamps.add(map("valid_at", null, "invalid_at", null));
            }
            return map("timestamps", timestamps);
        });
        llm.on(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, call -> map("valid_at", null, "invalid_at", null));
        llm.on(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE,
                call -> map("duplicate_facts", list(0), "contradicted_facts", list()));
        llm.on(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH, call -> map("summaries", list()));
        return llm;
    }

    private static RawEpisode raw(String name, String content, int minutes) {
        return RawEpisode.builder(name, content, "chat", EpisodeType.MESSAGE, T0.plusMinutes(minutes)).build();
    }

    private static Graphiti createGraphiti(InMemoryGraphDriver driver, FakeLlmClient llm) {
        return Graphiti.builder(driver).llmClient(llm).embedder(new FakeEmbedder())
                .crossEncoder(new LengthCrossEncoder()).groupLock(new InProcessGroupLock()).build();
    }

    private static List<String> sorted(List<String> values) {
        List<String> copy = new ArrayList<>(values);
        Collections.sort(copy);
        return copy;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void addEpisodeBulkExtractsAndMergesDuplicatesAcrossTheBatch(boolean useCombinedExtraction) {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        FakeLlmClient llm = worksAtLlm();
        try (Graphiti graphiti = createGraphiti(driver, llm)) {
            AddBulkEpisodeResults result = await(graphiti.addEpisodeBulk(AddEpisodeBulkRequest
                    .builder(list(raw("one", "Alice works at Acme.", 0), raw("two", "Alice works at Acme today.", 5)))
                    .groupId("bulk").useCombinedExtraction(useCombinedExtraction).build()));

            assertEquals(2, result.getEpisodes().size());
            assertEquals(list("Acme", "Alice"),
                    sorted(result.getNodes().stream().map(EntityNode::getName).collect(Collectors.toList())));
            assertEquals(1, result.getEdges().size());
            EntityEdge fact = result.getEdges().get(0);
            assertTrue(ALICE_FACTS.contains(fact.getFact()), fact.getFact());
            assertEquals(sorted(result.getEpisodes().stream().map(EpisodicNode::getUuid).collect(Collectors.toList())),
                    sorted(fact.getEpisodes()));
            for (EpisodicNode e : result.getEpisodes()) {
                assertEquals(list(fact.getUuid()), e.getEntityEdges());
            }
            assertEquals(4, result.getEpisodicEdges().size());
            assertTrue(result.getCommunities().isEmpty());

            assertEquals(useCombinedExtraction ? 2 : 0,
                    llm.callsFor(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE).size());
            assertEquals(useCombinedExtraction ? 0 : 2, llm.callsFor(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE).size());

            for (EntityNode n : result.getNodes()) {
                assertNotNull(n.getNameEmbedding());
            }
            assertNotNull(fact.getFactEmbedding());
            List<EntityNode> savedNodes = driver.entityNodeOps().getByGroupIds(list("bulk"));
            assertEquals(list("Acme", "Alice"),
                    sorted(savedNodes.stream().map(EntityNode::getName).collect(Collectors.toList())));
            List<EntityEdge> savedFacts = driver.entityEdgeOps().getByGroupIds(list("bulk"));
            assertEquals(1, savedFacts.size());
            assertEquals(fact.getUuid(), savedFacts.get(0).getUuid());
            List<EpisodicNode> savedEpisodes = driver.episodeNodeOps().getByGroupIds(list("bulk"));
            assertEquals(list("one", "two"),
                    sorted(savedEpisodes.stream().map(EpisodicNode::getName).collect(Collectors.toList())));
            for (EpisodicNode e : savedEpisodes) {
                assertEquals(list(fact.getUuid()), e.getEntityEdges());
            }
            for (EntityNode node : savedNodes) {
                assertEquals(2, driver.episodeNodeOps().getByEntityNodeUuid(node.getUuid()).size());
            }
        }
    }

    @Test
    void addEpisodeBulkUsesPreviousEpisodesAsContext() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        FakeLlmClient llm = worksAtLlm();
        try (Graphiti graphiti = createGraphiti(driver, llm)) {
            await(graphiti.addEpisodeBulk(AddEpisodeBulkRequest.builder(list(raw("first", "Alice works at Acme.", 0)))
                    .groupId("bulk").build()));

            await(graphiti.addEpisodeBulk(AddEpisodeBulkRequest
                    .builder(list(raw("second", "Bob works at Initech.", 10))).groupId("bulk").build()));

            List<com.tekthar.graphiti.maintenance.LlmCall> calls =
                    llm.callsFor(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE);
            String lastExtraction = calls.get(calls.size() - 1).text();
            assertTrue(lastExtraction.contains("\"content\": \"Alice works at Acme.\""), lastExtraction);
            assertEquals(list("Acme", "Alice", "Bob", "Initech"), sorted(driver.entityNodeOps()
                    .getByGroupIds(list("bulk")).stream().map(EntityNode::getName).collect(Collectors.toList())));
        }
    }

    @Test
    void addEpisodeBulkJoinsTheSagaInReferenceTimeOrder() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        FakeLlmClient llm = worksAtLlm();
        try (Graphiti graphiti = createGraphiti(driver, llm)) {
            AddBulkEpisodeResults result = await(graphiti.addEpisodeBulk(AddEpisodeBulkRequest
                    .builder(list(raw("later", "Bob works at Initech.", 10), raw("earlier", "Alice works at Acme.", 0)))
                    .groupId("bulk").saga("onboarding").build()));

            SagaNode saga = driver.sagaNodeOps().getByName("onboarding", "bulk");
            assertNotNull(saga);
            assertEquals(T0, saga.getCreatedAt());
            EpisodicNode earlier = result.getEpisodes().get(1);
            EpisodicNode later = result.getEpisodes().get(0);
            assertEquals(earlier.getUuid(), saga.getFirstEpisodeUuid());
            assertEquals(later.getUuid(), saga.getLastEpisodeUuid());
            assertEquals(1, driver.nextEpisodeEdgeOps().getByGroupIds(list("bulk")).size());
            assertEquals(earlier.getUuid(),
                    driver.nextEpisodeEdgeOps().getByGroupIds(list("bulk")).get(0).getSourceNodeUuid());
            assertEquals(2, driver.hasEpisodeEdgeOps().getByGroupIds(list("bulk")).size());
        }
    }

    // test_add_bulk: add_nodes_and_edges_bulk saves every node and edge as given.
    @Test
    void addNodesAndEdgesBulkSavesAndEmbeds() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        FakeEmbedder embedder = new FakeEmbedder();
        OffsetDateTime now = DateTimeUtils.utcNow();
        String group = "test_group";

        EpisodicNode episode1 = episode(group, now, "test_episode", "Alice likes Bob");
        EpisodicNode episode2 = episode(group, now, "test_episode_2", "Bob adores Alice");
        EntityNode entity1 = entity(group, now, "test_entity_1", list("Entity", "Person"), 30, "New York");
        EntityNode entity2 = entity(group, now, "test_entity_2", list("Entity", "Person2"), 25, "Los Angeles");
        EntityNode entity3 = entity(group, now, "test_entity_3", list("Entity", "City", "Location"), 25,
                "Los Angeles");
        EntityNode entity4 = entity(group, now, "test_entity_4", list("Entity"), 25, "Los Angeles");
        entity1.setNameEmbedding(embedder.create(entity1.getName()));

        EntityEdge edge1 = fact(group, now, entity1, entity2, "likes");
        EntityEdge edge2 = fact(group, now, entity3, entity4, "relates_to");

        List<EpisodicEdge> mentions = list(new EpisodicEdge(group, episode1.getUuid(), entity1.getUuid(), now),
                new EpisodicEdge(group, episode1.getUuid(), entity2.getUuid(), now),
                new EpisodicEdge(group, episode2.getUuid(), entity3.getUuid(), now),
                new EpisodicEdge(group, episode2.getUuid(), entity4.getUuid(), now));
        episode1.setEntityEdges(list(edge1.getUuid()));
        episode2.setEntityEdges(list(edge2.getUuid()));
        edge1.setEpisodes(list(episode1.getUuid(), episode2.getUuid()));
        edge2.setEpisodes(list(episode2.getUuid()));

        BulkUtils.addNodesAndEdgesBulk(driver, list(episode1, episode2), mentions,
                list(entity1, entity2, entity3, entity4), list(edge1, edge2), embedder, CancellationToken.NONE);

        // Only the missing embeddings were made: three names and two facts.
        assertEquals(1 + 5, embedder.createCalls + embedder.batches.stream().mapToInt(List::size).sum());
        for (EntityNode n : list(entity1, entity2, entity3, entity4)) {
            assertNotNull(n.getNameEmbedding());
        }
        for (EntityEdge e : list(edge1, edge2)) {
            assertNotNull(e.getFactEmbedding());
        }

        for (EpisodicNode episode : list(episode1, episode2)) {
            EpisodicNode saved = driver.episodeNodeOps().getByUuid(episode.getUuid());
            assertEquals(episode.getContent(), saved.getContent());
            assertEquals(episode.getEntityEdges(), saved.getEntityEdges());
        }

        for (EntityNode entity : list(entity1, entity2, entity3, entity4)) {
            EntityNode saved = driver.entityNodeOps().getByUuid(entity.getUuid());
            assertEquals(entity.getName(), saved.getName());
            assertEquals(sorted(entity.getLabels()), sorted(saved.getLabels()));
            assertEquals(entity.getSummary(), saved.getSummary());
            assertEquals(entity.getAttributes().get("location"), saved.getAttributes().get("location"));
        }

        for (EpisodicEdge mention : mentions) {
            EpisodicEdge saved = driver.episodicEdgeOps().getByUuid(mention.getUuid());
            assertEquals(mention.getSourceNodeUuid(), saved.getSourceNodeUuid());
            assertEquals(mention.getTargetNodeUuid(), saved.getTargetNodeUuid());
        }

        for (EntityEdge edge : list(edge1, edge2)) {
            EntityEdge saved = driver.entityEdgeOps().getByUuid(edge.getUuid());
            assertEquals(edge.getFact(), saved.getFact());
            assertEquals(edge.getEpisodes(), saved.getEpisodes());
            assertTrue(edge.getInvalidAt().isEqual(saved.getInvalidAt()));
            assertTrue(edge.getExpiredAt().isEqual(saved.getExpiredAt()));
        }
    }

    private static EpisodicNode episode(String group, OffsetDateTime now, String name, String content) {
        EpisodicNode episode = new EpisodicNode(name, group, EpisodeType.MESSAGE, "conversation message", content,
                now);
        episode.setCreatedAt(now);
        return episode;
    }

    private static EntityNode entity(String group, OffsetDateTime now, String name, List<String> labels, int age,
            String location) {
        EntityNode node = new EntityNode(name, group);
        node.setLabels(new ArrayList<>(labels));
        node.setCreatedAt(now);
        node.setSummary(name + " summary");
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("age", (long) age);
        attributes.put("location", location);
        node.setAttributes(attributes);
        return node;
    }

    private static EntityEdge fact(String group, OffsetDateTime now, EntityNode source, EntityNode target,
            String name) {
        EntityEdge edge = new EntityEdge(group, source.getUuid(), target.getUuid(), now, name,
                source.getName() + " relates to " + target.getName());
        edge.setExpiredAt(now);
        edge.setValidAt(now);
        edge.setInvalidAt(now);
        return edge;
    }
}
