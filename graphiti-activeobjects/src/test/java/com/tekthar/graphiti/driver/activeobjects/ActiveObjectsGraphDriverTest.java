// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects driver tests (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.inprocess.JsonValues;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Active Objects specifics the conformance suite does not cover: storage encodings, duplicates and the cache. */
class ActiveObjectsGraphDriverTest {
    private static final OffsetDateTime T0 = OffsetDateTime.of(2025, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private AoTestDatabase database;

    @BeforeEach
    void createDatabase() {
        database = AoTestDatabase.create();
    }

    @AfterEach
    void closeDatabase() {
        database.close();
    }

    private static EntityNode entity(String group, String name, float... embedding) {
        EntityNode n = new EntityNode(name, group);
        n.setCreatedAt(T0);
        n.setNameEmbedding(embedding.length == 0 ? null : embedding);
        return n;
    }

    private static List<String> names(List<EntityNode> nodes) {
        return nodes.stream().map(EntityNode::getName).collect(Collectors.toList());
    }

    private static List<EntityNode> search(ActiveObjectsGraphDriver driver, String query, String group) {
        return driver.searchOps().nodeFulltextSearch(query, SearchFilters.NONE, Collections.singletonList(group), 10);
    }

    // ------------------------------------------------------------------------------------------------ encodings

    @Test
    void longTextJsonAndEmbeddingsRoundTrip() {
        ActiveObjectsGraphDriver driver = new ActiveObjectsGraphDriver(database.activeObjects(), null);
        StringBuilder longText = new StringBuilder();
        while (longText.length() < 200_000) {
            longText.append("Grüße, 世界 😀 \"quoted\" 'single' \\ back\\slash\n\t");
        }
        String longName = "n".repeat(2_000);

        Random random = new Random(42);
        float[] vector = new float[1536];
        for (int i = 0; i < vector.length; i++) {
            vector[i] = random.nextFloat() * 2 - 1;
        }
        vector[0] = -0.0f;
        vector[1] = Float.MIN_VALUE;
        vector[2] = Float.MAX_VALUE;

        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("list", Arrays.asList(1L, 2.5, "three", null, true, Collections.singletonMap("deep", "x")));
        nested.put("big", longText.toString());
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("nested", nested);
        attributes.put("count", 9_007_199_254_740_993L);
        attributes.put("ratio", 0.1);
        attributes.put("flag", false);
        attributes.put("nothing", null);

        EntityNode node = entity("g", longName, vector);
        node.setSummary(longText.toString());
        node.setAttributes(attributes);
        node.setCreatedAt(T0.plusNanos(123_456_789));
        driver.entityNodeOps().save(node);

        EntityNode back = driver.entityNodeOps().getByUuid(node.getUuid());
        assertEquals(longName, back.getName());
        assertEquals(longText.toString(), back.getSummary());
        assertEquals(JsonValues.toJson(JsonValues.normalize(attributes)), JsonValues.toJson(back.getAttributes()));
        assertNull(back.getNameEmbedding());
        // Microsecond precision, in UTC.
        assertEquals(T0.plusNanos(123_456_000), back.getCreatedAt());
        assertEquals(ZoneOffset.UTC, back.getCreatedAt().getOffset());

        driver.entityNodeOps().loadEmbeddings(back);
        assertArrayEquals(vector, back.getNameEmbedding());
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(back.getNameEmbedding()[0]));

        EpisodicNode episode = new EpisodicNode("e", "g", EpisodeType.JSON, longText.toString(), longText.toString(),
                T0.withOffsetSameInstant(ZoneOffset.ofHours(5)));
        episode.setEpisodeMetadata(new LinkedHashMap<>());
        episode.setEntityEdges(Collections.nCopies(500, UUID.randomUUID().toString()));
        driver.episodeNodeOps().save(episode);
        EpisodicNode episodeBack = driver.episodeNodeOps().getByUuid(episode.getUuid());
        assertEquals(longText.toString(), episodeBack.getContent());
        assertEquals(longText.toString(), episodeBack.getSourceDescription());
        assertEquals(episode.getEntityEdges(), episodeBack.getEntityEdges());
        assertEquals(new LinkedHashMap<>(), episodeBack.getEpisodeMetadata());
        assertEquals(T0, episodeBack.getValidAt());

        // No metadata stays null, distinct from an empty map.
        EpisodicNode plain = new EpisodicNode("p", "g", EpisodeType.TEXT, "", "", T0);
        driver.episodeNodeOps().save(plain);
        EpisodicNode plainBack = driver.episodeNodeOps().getByUuid(plain.getUuid());
        assertNull(plainBack.getEpisodeMetadata());
        assertEquals("", plainBack.getContent());

        // An empty vector stays distinct from no vector.
        EntityNode empty = entity("g", "empty");
        empty.setNameEmbedding(new float[0]);
        driver.entityNodeOps().save(empty);
        driver.entityNodeOps().loadEmbeddings(empty);
        assertArrayEquals(new float[0], empty.getNameEmbedding());
    }

    @Test
    void vectorsAreBase64OfLittleEndianFloat32() {
        assertEquals("f32:AACAPwAAAMA=", Columns.encodeVector(new float[] {1.0f, -2.0f}));
        assertArrayEquals(new float[] {1.0f, -2.0f}, Columns.decodeVector("f32:AACAPwAAAMA="));
        assertNull(Columns.encodeVector(null));
        assertNull(Columns.decodeVector(null));
        assertThrows(IllegalStateException.class, () -> Columns.decodeVector("[1.0]"));
    }

    @Test
    void timestampsAreMicrosecondsSinceTheEpoch() {
        OffsetDateTime t = OffsetDateTime.of(1969, 12, 31, 23, 59, 59, 999_999_000, ZoneOffset.ofHours(-3));
        assertEquals(t.toInstant(), Columns.time(Columns.micros(t)).toInstant());
        assertEquals(-1L + 3L * 3_600_000_000L, Columns.micros(t));
        assertEquals(1_735_689_600_000_000L, Columns.micros(T0));
    }

    // ------------------------------------------------------------------------------------------------ storage

    @Test
    void duplicateRowsReadAsTheLatestAndASaveReplacesThem() {
        ActiveObjectsGraphDriver driver = new ActiveObjectsGraphDriver(database.activeObjects(), null);
        EntityNode first = entity("g", "first");
        EntityNode second = entity("g", "second");
        second.setUuid(first.getUuid());
        // Two concurrent inserts of one id, as two racing transactions could leave.
        database.activeObjects().executeInTransaction(() -> {
            database.activeObjects().create(AoEntity.class, Tables.ENTITIES.row(Tables.ENTITIES.normalize(first)));
            database.activeObjects().create(AoEntity.class, Tables.ENTITIES.row(Tables.ENTITIES.normalize(second)));
            return null;
        });

        assertEquals("second", driver.entityNodeOps().getByUuid(first.getUuid()).getName());
        assertEquals(Collections.singletonList("second"),
                names(driver.entityNodeOps().getByGroupIds(Collections.singletonList("g"))));
        assertEquals(Collections.singletonList("second"), names(search(driver, "second first", "g")));

        EntityNode third = entity("g", "third");
        third.setUuid(first.getUuid());
        driver.entityNodeOps().save(third);
        assertEquals(1, database.activeObjects().count(AoEntity.class, "UUID = ?", first.getUuid()));
        assertEquals("third", driver.entityNodeOps().getByUuid(first.getUuid()).getName());
    }

    @Test
    void nullTextReadsAsEmptyAsOracleStoresEmptyStrings() {
        ActiveObjectsGraphDriver driver = new ActiveObjectsGraphDriver(database.activeObjects(), null);
        EntityNode node = entity("", "");
        Map<String, Object> row = Tables.ENTITIES.row(Tables.ENTITIES.normalize(node));
        row.put("GROUP_ID", null);
        row.put("NODE_NAME", null);
        row.put("SUMMARY", null);
        database.activeObjects().executeInTransaction(() -> database.activeObjects().create(AoEntity.class, row));

        EntityNode back = driver.entityNodeOps().getByUuid(node.getUuid());
        assertEquals("", back.getName());
        assertEquals("", back.getGroupId());
        assertEquals("", back.getSummary());
        assertEquals(Collections.singletonList(node.getUuid()),
                driver.entityNodeOps().getByGroupIds(Collections.singletonList("")).stream()
                        .map(EntityNode::getUuid).collect(Collectors.toList()));
        assertEquals(Collections.singletonList(""), driver.graphOps().getEntityGroupIds());
        driver.graphOps().clearData(Collections.singletonList(""));
        assertTrue(driver.entityNodeOps().getByUuids(Collections.singletonList(node.getUuid())).isEmpty());
    }

    @Test
    void largeIdListsAreSplitIntoChunks() {
        ActiveObjectsGraphDriver driver = new ActiveObjectsGraphDriver(database.activeObjects(), null);
        List<EntityNode> nodes = new ArrayList<>();
        for (int i = 0; i < AoStore.CHUNK * 2 + 17; i++) {
            nodes.add(entity("g", "entity " + i));
        }
        driver.entityNodeOps().saveBulk(nodes);
        List<String> uuids = nodes.stream().map(EntityNode::getUuid).collect(Collectors.toList());
        assertEquals(uuids, driver.entityNodeOps().getByUuids(uuids).stream().map(EntityNode::getUuid)
                .collect(Collectors.toList()));
        assertEquals(uuids.size(), driver.graphOps().countEpisodeMentions(uuids).size());
        driver.entityNodeOps().deleteByUuids(uuids);
        assertTrue(driver.entityNodeOps().getByGroupIds(Collections.singletonList("g")).isEmpty());
    }

    // ------------------------------------------------------------------------------------------------ search cache

    @Test
    void theSearchSnapshotIsReusedUntilTheDriverWrites() {
        ActiveObjectsGraphDriver driver = new ActiveObjectsGraphDriver(database.activeObjects(), null);
        driver.entityNodeOps().save(entity("g", "alpha", 1, 0, 0));
        assertEquals(0, driver.searchSnapshotLoadCount());

        assertEquals(Collections.singletonList("alpha"), names(search(driver, "alpha", "g")));
        assertEquals(1, driver.searchSnapshotLoadCount());
        search(driver, "beta", "other");
        driver.searchOps().nodeSimilaritySearch(new float[] {1, 0, 0}, SearchFilters.NONE, null, 10, 0.5);
        assertEquals(1, driver.searchSnapshotLoadCount());

        // Every kind of write invalidates it: saves, deletes, bulk saves and maintenance.
        driver.entityNodeOps().save(entity("g", "alpha two"));
        assertEquals(Arrays.asList("alpha", "alpha two"),
                names(search(driver, "alpha", "g")).stream().sorted().collect(Collectors.toList()));
        assertEquals(2, driver.searchSnapshotLoadCount());

        driver.graphOps().clearData(Collections.singletonList("g"));
        assertTrue(search(driver, "alpha", "g").isEmpty());
        assertEquals(3, driver.searchSnapshotLoadCount());

        EntityNode gamma = entity("g", "gamma");
        driver.addNodesAndEdgesBulk(Collections.emptyList(), Collections.emptyList(),
                Collections.singletonList(gamma), Collections.emptyList());
        assertEquals(Collections.singletonList("gamma"), names(search(driver, "gamma", "g")));
        driver.entityNodeOps().delete(gamma);
        assertTrue(search(driver, "gamma", "g").isEmpty());
        assertEquals(5, driver.searchSnapshotLoadCount());

        // Reads do not.
        driver.entityNodeOps().getByGroupIds(Collections.singletonList("g"));
        search(driver, "gamma", "g");
        assertEquals(5, driver.searchSnapshotLoadCount());
    }

    @Test
    void writesFromAnotherNodeAreSeenAfterTheMaximumAgeOrAnInvalidation() {
        AtomicLong now = new AtomicLong();
        ActiveObjectsGraphDriver node1 = new ActiveObjectsGraphDriver(database.activeObjects(),
                Duration.ofSeconds(10), now::get);
        // Another cluster node: its own driver over the same tables.
        ActiveObjectsGraphDriver node2 = new ActiveObjectsGraphDriver(database.activeObjects(), null);

        node1.entityNodeOps().save(entity("g", "delta"));
        assertEquals(Collections.singletonList("delta"), names(search(node1, "delta epsilon", "g")));

        node2.entityNodeOps().save(entity("g", "epsilon"));
        // Records are read from the tables, so gets see it at once; search uses the snapshot until it expires.
        assertEquals(2, node1.entityNodeOps().getByGroupIds(Collections.singletonList("g")).size());
        now.addAndGet(Duration.ofSeconds(9).toNanos());
        assertEquals(Collections.singletonList("delta"), names(search(node1, "delta epsilon", "g")));
        assertEquals(1, node1.searchSnapshotLoadCount());

        now.addAndGet(Duration.ofSeconds(2).toNanos());
        assertEquals(2, search(node1, "delta epsilon", "g").size());
        assertEquals(2, node1.searchSnapshotLoadCount());

        node2.entityNodeOps().save(entity("g", "zeta"));
        assertTrue(search(node1, "zeta", "g").isEmpty());
        node1.invalidateSearchCache();
        assertEquals(Collections.singletonList("zeta"), names(search(node1, "zeta", "g")));
        assertEquals(3, node1.searchSnapshotLoadCount());
    }

    @Test
    void aZeroMaximumAgeLoadsTheGraphForEverySearch() {
        ActiveObjectsGraphDriver driver = new ActiveObjectsGraphDriver(database.activeObjects(), Duration.ZERO);
        ActiveObjectsGraphDriver other = new ActiveObjectsGraphDriver(database.activeObjects(), null);
        other.entityNodeOps().save(entity("g", "eta"));
        assertEquals(Collections.singletonList("eta"), names(search(driver, "eta", "g")));
        other.entityNodeOps().save(entity("g", "eta two"));
        assertEquals(2, search(driver, "eta", "g").size());
        assertEquals(2, driver.searchSnapshotLoadCount());
    }

    @Test
    void theDefaultMaximumAgeIsOneMinuteAndNegativeAgesAreRejected() {
        assertEquals(Duration.ofMinutes(1), ActiveObjectsGraphDriver.DEFAULT_SEARCH_CACHE_MAX_AGE);
        assertThrows(IllegalArgumentException.class,
                () -> new ActiveObjectsGraphDriver(database.activeObjects(), Duration.ofSeconds(-1)));
        assertEquals("activeobjects", new ActiveObjectsGraphDriver(database.activeObjects()).getProvider());
    }

    @Test
    void searchSeesEmbeddingsFactsAndEpisodesFromTheSnapshot() {
        ActiveObjectsGraphDriver driver = new ActiveObjectsGraphDriver(database.activeObjects(), null);
        EntityNode a = entity("g", "Alice", 1, 0, 0);
        EntityNode b = entity("g", "Bob", 0, 1, 0);
        EntityEdge fact = new EntityEdge("g", a.getUuid(), b.getUuid(), T0, "KNOWS", "Alice knows Bob");
        fact.setFactEmbedding(new float[] {0, 0, 1});
        EpisodicNode episode = new EpisodicNode("e", "g", EpisodeType.TEXT, "chat", "Alice met Bob", T0);
        driver.addNodesAndEdgesBulk(Collections.singletonList(episode), Collections.emptyList(), Arrays.asList(a, b),
                Collections.singletonList(fact));

        List<EntityNode> similar = driver.searchOps().nodeSimilaritySearch(new float[] {0.9f, 0.1f, 0},
                SearchFilters.NONE, Collections.singletonList("g"), 10, 0.8);
        assertEquals(Collections.singletonList("Alice"), names(similar));
        assertNull(similar.get(0).getNameEmbedding());
        assertEquals(1, driver.searchOps().edgeSimilaritySearch(new float[] {0, 0, 1}, null, null,
                SearchFilters.NONE, Collections.singletonList("g"), 10, 0.8).size());
        assertEquals(1, driver.searchOps().episodeFulltextSearch("met", SearchFilters.NONE,
                Collections.singletonList("g"), 10).size());
        assertEquals(Collections.singletonList("Bob"), names(driver.searchOps().nodeBfsSearch(
                Collections.singletonList(a.getUuid()), SearchFilters.NONE, 1, null, 10)));
        assertEquals(1, driver.searchSnapshotLoadCount());
    }

    @Test
    void concurrentWritesAndSearchesAreSafe() throws Exception {
        ActiveObjectsGraphDriver driver = new ActiveObjectsGraphDriver(database.activeObjects(), null);
        int threads = 6;
        int perThread = 15;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                String group = "group" + t;
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < perThread; i++) {
                        driver.entityNodeOps().save(entity(group, "kappa " + i, 1, i, 0));
                        search(driver, "kappa", group);
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get(2, TimeUnit.MINUTES);
            }
        } finally {
            pool.shutdownNow();
        }
        for (int t = 0; t < threads; t++) {
            assertEquals(perThread, driver.entityNodeOps().getByGroupIds(Collections.singletonList("group" + t))
                    .size());
            assertEquals(10, search(driver, "kappa", "group" + t).size());
        }
    }
}
