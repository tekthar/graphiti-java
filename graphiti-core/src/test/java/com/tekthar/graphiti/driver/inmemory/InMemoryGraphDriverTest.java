// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/InMemory/InMemoryGraphDriverTests.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.inmemory;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.inprocess.Bm25;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.SagaNode;
import com.tekthar.graphiti.search.SearchDefaults;
import com.tekthar.graphiti.search.SearchFilters;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Behaviour specific to the in-memory driver: BM25 ranking, copies, thread safety and persistence. */
class InMemoryGraphDriverTest {
    private static final String GROUP = "g";
    private static final OffsetDateTime CREATED = OffsetDateTime.of(2025, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final int LIMIT = SearchDefaults.RELEVANT_SCHEMA_LIMIT;
    private static final double MIN_SCORE = SearchDefaults.DEFAULT_MIN_SCORE;

    private static EntityNode entity(String name) {
        return entity(name, "");
    }

    private static EntityNode entity(String name, String summary) {
        EntityNode node = new EntityNode(name, GROUP);
        node.setSummary(summary);
        node.setCreatedAt(CREATED);
        return node;
    }

    private static List<String> ids(List<EntityNode> nodes) {
        return nodes.stream().map(EntityNode::getUuid).collect(Collectors.toList());
    }

    @Test
    void providerIsMemory() {
        assertEquals("memory", new InMemoryGraphDriver().getProvider());
    }

    @Test
    void bm25PrefersRareTerms() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        EntityNode common = entity("apple banana");
        EntityNode rare = entity("apple cherry");
        driver.entityNodeOps().saveBulk(List.of(common, rare, entity("banana"), entity("banana split")));

        List<EntityNode> result = driver.searchOps().nodeFulltextSearch("banana cherry", SearchFilters.NONE, null,
                LIMIT);

        assertEquals(rare.getUuid(), result.get(0).getUuid());
    }

    @Test
    void bm25PrefersShorterFieldsAndMoreOccurrences() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        EntityNode shortName = entity("otter");
        EntityNode longName = entity("otter river valley lake mountain");
        EntityNode repeated = entity("otter otter otter river valley lake mountain");
        driver.entityNodeOps().saveBulk(List.of(longName, shortName, repeated));

        List<EntityNode> result = driver.searchOps().nodeFulltextSearch("otter", SearchFilters.NONE, null, LIMIT);

        assertEquals(List.of(shortName.getUuid(), repeated.getUuid(), longName.getUuid()), ids(result));
    }

    @Test
    void tokenizerFollowsLuceneStandardTokenizerWordBoundaries() {
        // Underscores join (Neo4j indexes relation names like WORKS_AT as one term); hyphens and slashes split.
        assertEquals(List.of("works_at", "acme", "co", "2024", "café", "naïve"),
                Bm25.tokenize("WORKS_AT Acme-Co, 2024! Café/naïve"));

        // Apostrophes, periods and colons join letters; periods, commas and semicolons join digits.
        assertEquals(List.of("alice's", "can't", "u.s.a", "foo:bar", "2026.03", "1,000", "end"),
                Bm25.tokenize("Alice's can't U.S.A foo:bar 2026.03 1,000 end."));

        // Arabic letters and their combining marks stay in one word.
        assertEquals(List.of("مُحَمَّد", "العلي"), Bm25.tokenize("مُحَمَّد العلي"));
        assertTrue(Bm25.tokenize("  ...  ").isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnedRecordsAreCopies() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        EntityNode node = entity("Alice");
        node.getAttributes().put("tags", new ArrayList<>(List.of("a")));
        driver.entityNodeOps().save(node);

        // Changing the saved object or a returned one does not change what is stored.
        node.setName("Changed");
        EntityNode loaded = driver.entityNodeOps().getByUuid(node.getUuid());
        loaded.setSummary("changed");
        ((List<Object>) loaded.getAttributes().get("tags")).add("b");

        EntityNode again = driver.entityNodeOps().getByUuid(node.getUuid());
        assertEquals("Alice", again.getName());
        assertEquals("", again.getSummary());
        assertEquals(List.of("a"), again.getAttributes().get("tags"));
    }

    @Test
    void embeddingsAreCopiedOnSaveAndLoad() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        EntityNode node = entity("Alice");
        float[] vector = {1, 0, 0};
        node.setNameEmbedding(vector);
        driver.entityNodeOps().save(node);
        vector[0] = 9;

        EntityNode loaded = driver.entityNodeOps().getByUuid(node.getUuid());
        driver.entityNodeOps().loadEmbeddings(loaded);
        assertArrayEquals(new float[] {1, 0, 0}, loaded.getNameEmbedding());
        loaded.getNameEmbedding()[0] = 7;

        EntityNode again = driver.entityNodeOps().getByUuid(node.getUuid());
        driver.entityNodeOps().loadEmbeddings(again);
        assertArrayEquals(new float[] {1, 0, 0}, again.getNameEmbedding());
    }

    /** A plain object, serialised by its getters, as the .NET test's anonymous record. */
    public static final class Record {
        public String getName() {
            return "x";
        }

        public int getCount() {
            return 2;
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void attributeValuesComeBackJsonShaped() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        EntityNode node = entity("Alice");
        node.getAttributes().put("int", 3);
        node.getAttributes().put("float", 0.1f);
        node.getAttributes().put("array", new int[] {1, 2});
        node.getAttributes().put("date", OffsetDateTime.of(2025, 1, 2, 0, 0, 0, 0, ZoneOffset.UTC));
        node.getAttributes().put("record", new Record());
        driver.entityNodeOps().save(node);

        Map<String, Object> attributes = driver.entityNodeOps().getByUuid(node.getUuid()).getAttributes();

        assertEquals(3L, attributes.get("int"));
        assertEquals(0.1, attributes.get("float"));
        assertEquals(List.of(1L, 2L), attributes.get("array"));
        assertEquals("2025-01-02T00:00:00+00:00", attributes.get("date"));
        Map<String, Object> record = assertInstanceOf(Map.class, attributes.get("record"));
        assertEquals("x", record.get("name"));
        assertEquals(2L, record.get("count"));
    }

    @Test
    void concurrentWritesAndReadsAreSafe() throws Exception {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        EntityNode hub = entity("hub");
        driver.entityNodeOps().save(hub);

        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                int worker = i;
                tasks.add(executor.submit(() -> {
                    for (int j = 0; j < 50; j++) {
                        EntityNode node = entity("node " + worker + " " + j, "parallel worker");
                        node.setNameEmbedding(new float[] {1, worker, j});
                        driver.entityNodeOps().save(node);
                        driver.entityEdgeOps().save(new EntityEdge(GROUP, hub.getUuid(), node.getUuid(), CREATED,
                                "LINKS", "hub links node"));
                        driver.searchOps().nodeFulltextSearch("parallel", SearchFilters.NONE, null, LIMIT);
                        driver.searchOps().nodeSimilaritySearch(new float[] {1, 0, 0}, SearchFilters.NONE, null,
                                LIMIT, MIN_SCORE);
                        driver.searchOps().edgeBfsSearch(List.of(hub.getUuid()), 2, SearchFilters.NONE, null,
                                LIMIT);
                        if (j % 10 == 0) {
                            driver.entityNodeOps().delete(node);
                        }
                    }
                }));
            }
            for (Future<?> task : tasks) {
                task.get();
            }
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1 + (32 * 45), driver.entityNodeOps().getByGroupIds(List.of(GROUP)).size());
        assertEquals(32 * 45, driver.entityEdgeOps().getByGroupIds(List.of(GROUP)).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void theGraphRoundTripsThroughAJsonFile() throws IOException {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        EntityNode alice = entity("Alice", "An engineer.");
        alice.setLabels(List.of("Person"));
        alice.setNameEmbedding(new float[] {1, 0, 0});
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("list", new ArrayList<>(Arrays.asList(1L, "x", null)));
        alice.getAttributes().put("nested", nested);
        EntityNode bob = entity("Bob");
        EpisodicNode episode = new EpisodicNode("episode", GROUP, EpisodeType.MESSAGE, "chat", "Alice met Bob.",
                OffsetDateTime.of(2025, 1, 2, 3, 4, 5, 0, ZoneOffset.ofHours(2)));
        episode.setCreatedAt(CREATED);
        episode.setEpisodeMetadata(new LinkedHashMap<>(Map.of("k", "v")));
        EntityEdge fact = new EntityEdge(GROUP, alice.getUuid(), bob.getUuid(), CREATED, "MET", "Alice met Bob.");
        fact.setFactEmbedding(new float[] {0, 1, 0});
        fact.setEpisodes(List.of(episode.getUuid()));
        fact.setValidAt(CREATED);
        EpisodicEdge mention = new EpisodicEdge(GROUP, episode.getUuid(), alice.getUuid(), CREATED);
        driver.addNodesAndEdgesBulk(List.of(episode), List.of(mention), List.of(alice, bob), List.of(fact));
        CommunityNode community = new CommunityNode("c", GROUP);
        community.setNameEmbedding(new float[] {0, 0, 1});
        community.setCreatedAt(CREATED);
        driver.communityNodeOps().save(community);
        SagaNode saga = new SagaNode("s", GROUP);
        saga.setCreatedAt(CREATED);
        saga.setLastSummarizedAt(CREATED);
        driver.sagaNodeOps().save(saga);
        driver.hasEpisodeEdgeOps().save(new HasEpisodeEdge(GROUP, saga.getUuid(), episode.getUuid(), CREATED));

        Path path = Files.createTempDirectory("graphiti-java").resolve("graph-" + UUID.randomUUID() + ".json");
        try {
            driver.saveToFile(path);
            InMemoryGraphDriver loaded = InMemoryGraphDriver.loadFromFile(path);

            EntityNode loadedAlice = loaded.entityNodeOps().getByUuid(alice.getUuid());
            assertEquals("An engineer.", loadedAlice.getSummary());
            assertEquals(List.of("Person", "Entity"), loadedAlice.getLabels());
            Map<String, Object> loadedNested = assertInstanceOf(Map.class, loadedAlice.getAttributes().get("nested"));
            assertEquals(Arrays.asList(1L, "x", null), loadedNested.get("list"));
            loaded.entityNodeOps().loadEmbeddings(loadedAlice);
            assertArrayEquals(new float[] {1f, 0f, 0f}, loadedAlice.getNameEmbedding());

            EpisodicNode loadedEpisode = loaded.episodeNodeOps().getByUuid(episode.getUuid());
            assertEquals(EpisodeType.MESSAGE, loadedEpisode.getSource());
            assertEquals(episode.getValidAt().toInstant(), loadedEpisode.getValidAt().toInstant());
            assertEquals(ZoneOffset.UTC, loadedEpisode.getValidAt().getOffset());
            assertEquals("v", loadedEpisode.getEpisodeMetadata().get("k"));

            EntityEdge loadedFact = loaded.entityEdgeOps().getByUuid(fact.getUuid());
            assertEquals(List.of(episode.getUuid()), loadedFact.getEpisodes());
            loaded.entityEdgeOps().loadEmbeddings(loadedFact);
            assertArrayEquals(new float[] {0f, 1f, 0f}, loadedFact.getFactEmbedding());

            assertEquals(1, loaded.episodicEdgeOps().getByGroupIds(List.of(GROUP)).size());
            assertEquals(1, loaded.hasEpisodeEdgeOps().getByGroupIds(List.of(GROUP)).size());
            assertEquals(CREATED, loaded.sagaNodeOps().getByUuid(saga.getUuid()).getLastSummarizedAt());
            assertEquals(1, loaded.searchOps().communitySimilaritySearch(new float[] {0, 0, 1}, null, LIMIT,
                    MIN_SCORE).size());
        } finally {
            Files.deleteIfExists(path);
            Files.deleteIfExists(path.getParent());
        }
    }

    @Test
    void theFileHasGraphitiNetsShape() throws IOException {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        EpisodicNode episode = new EpisodicNode("episode", GROUP, EpisodeType.FACT_TRIPLE, "chat", "content",
                CREATED);
        episode.setCreatedAt(CREATED);
        driver.episodeNodeOps().save(episode);

        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        driver.save(out);
        String json = out.toString(StandardCharsets.UTF_8);

        assertTrue(json.startsWith("{\"Version\":1,\"Episodes\":[{\"Uuid\":\"" + episode.getUuid() + "\""), json);
        assertTrue(json.contains("\"Source\":\"FactTriple\""), json);
        assertTrue(json.contains("\"ValidAt\":\"2025-01-01T00:00:00+00:00\""), json);
    }

    @Test
    void aFailedSaveKeepsThePreviousFile() throws IOException {
        Path directory = Files.createTempDirectory("graphiti-java");
        Path path = directory.resolve("graph-" + UUID.randomUUID() + ".json");
        try {
            new InMemoryGraphDriver().saveToFile(path);
            String previous = Files.readString(path);

            CancellationToken cancellation = new CancellationToken();
            cancellation.cancel();
            assertThrows(CancellationException.class,
                    () -> new InMemoryGraphDriver().saveToFile(path, cancellation));

            assertEquals(previous, Files.readString(path));
            assertFalse(Files.exists(path.resolveSibling(path.getFileName() + ".tmp")));
        } finally {
            Files.deleteIfExists(path);
            Files.deleteIfExists(directory);
        }
    }

    @Test
    void loadingRejectsAnUnknownFileVersion() {
        ByteArrayInputStream stream = new ByteArrayInputStream("{\"Version\": 99}".getBytes(StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> InMemoryGraphDriver.load(stream));
    }
}
