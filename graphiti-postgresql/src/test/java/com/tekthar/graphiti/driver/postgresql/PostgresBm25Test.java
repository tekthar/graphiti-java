// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/PostgresBm25Tests.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.GROUP;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.community;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.edgeIds;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.entity;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.episode;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.fact;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.nodeIds;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import java.sql.Array;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * BM25 keyword ranking: the PostgreSQL driver returns the same records in the same order as the in-memory driver
 * (whose BM25 reproduces upstream's Lucene indexes), and keeps its collection statistics exact.
 */
class PostgresBm25Test {
    private static final String[] VOCABULARY = makeVocabulary(400);

    private final String schema = TestDatabase.newSchema();

    @BeforeEach
    void requireDatabase() {
        Assumptions.assumeTrue(TestDatabase.skipReason() == null, TestDatabase.skipReason());
    }

    @AfterEach
    void dropSchema() {
        if (TestDatabase.skipReason() == null) {
            TestDatabase.dropSchema(schema);
        }
    }

    private PostgresGraphOptions.Builder options() {
        return PostgresGraphOptions.builder().schema(schema).embeddingDimension(4);
    }

    private PostgresDriver create(PostgresGraphOptions.Builder options) {
        PostgresDriver driver = new PostgresDriver(TestDatabase.dataSource(), options.build());
        driver.graphOps().buildIndicesAndConstraints(false);
        return driver;
    }

    @Test
    void fulltextOrderMatchesTheInMemoryDriverOnAMixedCorpus() {
        PostgresDriver postgres = create(options());
        InMemoryGraphDriver memory = new InMemoryGraphDriver();
        Random random = new Random(11);
        String[] groups = {"g-1", "g-2", "g-3"};

        List<EntityNode> entities = new ArrayList<>(Arrays.asList(
                // Hand-written edge cases: Lucene token rules, case, repeats, ties (identical text), empty fields.
                entity("Alice Chen", "g-1", "Alice works at Acme; Alice's manager is Bob.", null, "e-01"),
                entity("Bob", "g-1", "Bob can't attend: the meeting moved to 2026.03, budget 1,000 USD.", null,
                        "e-02"),
                entity("ACME Corp", "g-1", "", null, "e-03"),
                entity("Acme", "g-2", "acme acme acme ACME", null, "e-04"),
                entity("Twin", "g-2", "identical words here", null, "e-06"),
                entity("Twin", "g-2", "identical words here", null, "e-05"),
                entity("u.s.a office", "g-3", "ADDED_TO_WORKSPACE by admin", null, "e-07"),
                entity("المهندسون", "g-3", "المهندسون يعملون في الشركة", null, "e-08"),
                entity("Café naïve", "g-3", "Crème brûlée at the café", null, "e-09")));
        for (int i = 0; i < 150; i++) {
            entities.add(entity(text(random, 1 + random.nextInt(3)), groups[i % 3], text(random, random.nextInt(30)),
                    null, String.format(Locale.ROOT, "e-gen-%03d", i)));
        }

        List<EntityEdge> facts = new ArrayList<>(Arrays.asList(
                fact(entities.get(0), entities.get(1), "Alice manages Bob at Acme since 2024.", "MANAGES"),
                fact(entities.get(1), entities.get(0), "Bob was ADDED_TO_WORKSPACE acme by Alice.",
                        "ADDED_TO_WORKSPACE"),
                fact(entities.get(0), entities.get(2), "Alice works at ACME Corp.", "WORKS_AT"),
                fact(entities.get(3), entities.get(2), "acme is acme", "SAME_AS")));
        for (int i = 0; i < 300; i++) {
            EntityNode source = entities.get(random.nextInt(entities.size()));
            EntityNode target = entities.get(random.nextInt(entities.size()));
            facts.add(fact(source, target, text(random, 3 + random.nextInt(15)),
                    VOCABULARY[random.nextInt(20)].toUpperCase(Locale.ROOT) + "_"
                            + VOCABULARY[random.nextInt(20)].toUpperCase(Locale.ROOT),
                    null, source.getGroupId()));
        }

        List<EpisodicNode> episodes = new ArrayList<>(Arrays.asList(
                episode("Alice: can't make it, the budget is 1,000.", "g-1", EpisodeType.MESSAGE, "chat log", "ep-1"),
                episode("{\"name\": \"Acme\", \"plan\": \"pro\"}", "g-1", EpisodeType.JSON, "crm", "ep-2"),
                episode("المهندسون يعملون في المشاريع الكبيرة", "g-3", EpisodeType.MESSAGE, "chat", "ep-3")));
        for (int i = 0; i < 60; i++) {
            episodes.add(episode(text(random, 20 + random.nextInt(80)), groups[i % 3], EpisodeType.values()[i % 3],
                    text(random, random.nextInt(4)), String.format(Locale.ROOT, "ep-gen-%02d", i)));
        }

        List<CommunityNode> communities = new ArrayList<>(Arrays.asList(community("Acme people", "g-1"),
                community("acme", "g-2")));
        for (int i = 0; i < 30; i++) {
            communities.add(community(text(random, 1 + random.nextInt(4)), groups[i % 3]));
        }

        for (GraphDriver driver : Arrays.<GraphDriver>asList(postgres, memory)) {
            driver.entityNodeOps().saveBulk(entities);
            driver.entityEdgeOps().saveBulk(facts);
            driver.episodeNodeOps().saveBulk(episodes);
            driver.communityNodeOps().saveBulk(communities);
        }

        // Re-saving rows (upserts) and deleting some keeps the statistics in step.
        both(postgres, memory, d -> d.entityNodeOps().save(entity("Twin", "g-2", "changed words", null, "e-06")));
        both(postgres, memory, d -> d.entityNodeOps().deleteByUuids(
                Arrays.asList(entities.get(10).getUuid(), entities.get(11).getUuid())));
        both(postgres, memory, d -> d.entityEdgeOps().deleteByUuids(Collections.singletonList(facts.get(10).getUuid())));

        List<String> queries = new ArrayList<>(Arrays.asList("Alice", "alice bob acme", "acme acme", "ACME Corp",
                "can't", "can", "1,000", "2026.03", "u.s.a", "added_to_workspace", "workspace", "identical words",
                "المهندسون", "café", "Alice's", "budget meeting", "json crm", "message", "!!!", "manages works_at"));
        for (int i = 0; i < 25; i++) {
            queries.add(text(random, 1 + random.nextInt(6)));
        }

        List<List<String>> groupSets = Arrays.asList(null, Collections.singletonList("g-1"), Arrays.asList("g-2", "g-3"));
        for (String query : queries) {
            for (List<String> groupIds : groupSets) {
                for (int limit : new int[] {3, 1000}) {
                    String because = "query \"" + query + "\", groups " + groupIds + ", limit " + limit;
                    assertEquals(
                            nodeIds(memory.searchOps().nodeFulltextSearch(query, SearchFilters.NONE, groupIds, limit)),
                            nodeIds(postgres.searchOps().nodeFulltextSearch(query, SearchFilters.NONE, groupIds, limit)),
                            "entities: " + because);
                    assertEquals(
                            edgeIds(memory.searchOps().edgeFulltextSearch(query, SearchFilters.NONE, groupIds, limit)),
                            edgeIds(postgres.searchOps().edgeFulltextSearch(query, SearchFilters.NONE, groupIds, limit)),
                            "facts: " + because);
                    assertEquals(
                            nodeIds(memory.searchOps().episodeFulltextSearch(query, SearchFilters.NONE, groupIds,
                                    limit)),
                            nodeIds(postgres.searchOps().episodeFulltextSearch(query, SearchFilters.NONE, groupIds,
                                    limit)),
                            "episodes: " + because);
                    assertEquals(
                            nodeIds(memory.searchOps().communityFulltextSearch(query, groupIds, limit)),
                            nodeIds(postgres.searchOps().communityFulltextSearch(query, groupIds, limit)),
                            "communities: " + because);
                }
            }
        }

        // A sanity check that the comparison is not vacuous: four repeats in a short summary win.
        assertEquals("e-04", postgres.searchOps().nodeFulltextSearch("acme", SearchFilters.NONE,
                Arrays.asList("g-1", "g-2"), 2).get(0).getUuid());
    }

    @Test
    void rowsWithOnlyCommonTermsAreSkippedWithoutChangingTheRanking() {
        // Enough rows that a query mixing rare and common terms first scores the rows with its rare terms only.
        PostgresDriver postgres = create(options());
        InMemoryGraphDriver memory = new InMemoryGraphDriver();
        Random random = new Random(5);
        List<EntityNode> people = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            people.add(entity("person " + i, GROUP, "", null, String.format(Locale.ROOT, "p-%02d", i)));
        }
        List<EntityEdge> facts = new ArrayList<>();
        for (int i = 0; i < 6000; i++) {
            facts.add(fact(people.get(i % 50), people.get((i * 7) % 50), text(random, 6 + random.nextInt(10)),
                    i % 4 == 0 ? "KNOWS" : "LIKES"));
        }
        for (GraphDriver driver : Arrays.<GraphDriver>asList(postgres, memory)) {
            driver.entityNodeOps().saveBulk(people);
            driver.entityEdgeOps().saveBulk(facts);
        }

        SearchFilters knows = SearchFilters.builder().edgeTypes(Collections.singletonList("KNOWS")).build();
        List<String> group = Collections.singletonList(GROUP);
        for (int i = 0; i < 30; i++) {
            // Common words (the top of the vocabulary) mixed with rare ones (the tail).
            List<String> words = new ArrayList<>();
            int common = 1 + random.nextInt(3);
            for (int w = 0; w < common; w++) {
                words.add(VOCABULARY[random.nextInt(3)]);
            }
            int rare = 1 + random.nextInt(3);
            for (int w = 0; w < rare; w++) {
                words.add(VOCABULARY[200 + random.nextInt(200)]);
            }
            String query = String.join(" ", words);
            for (SearchFilters filter : Arrays.asList(SearchFilters.NONE, knows)) {
                for (int limit : new int[] {1, 10}) {
                    assertEquals(edgeIds(memory.searchOps().edgeFulltextSearch(query, filter, group, limit)),
                            edgeIds(postgres.searchOps().edgeFulltextSearch(query, filter, group, limit)),
                            "query \"" + query + "\", limit " + limit);
                }
            }
        }
    }

    @Test
    void statisticsStayExactUnderConcurrentWrites() throws Exception {
        PostgresDriver postgres = create(options());
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> workers = new ArrayList<>();
            for (int w = 0; w < 8; w++) {
                int worker = w;
                workers.add(pool.submit(() -> {
                    Random random = new Random(worker);
                    List<EntityNode> mine = new ArrayList<>();
                    for (int i = 0; i < 60; i++) {
                        int action = random.nextInt(4);
                        if (action == 0 && !mine.isEmpty()) {
                            EntityNode gone = mine.remove(random.nextInt(mine.size()));
                            postgres.entityNodeOps().deleteByUuids(Collections.singletonList(gone.getUuid()));
                        } else if (action == 1 && !mine.isEmpty()) {
                            EntityNode changed = mine.get(random.nextInt(mine.size()));
                            postgres.entityNodeOps().save(entity(changed.getName(), changed.getGroupId(),
                                    text(random, random.nextInt(20)), null, changed.getUuid()));
                        } else {
                            List<EntityNode> batch = new ArrayList<>();
                            int size = 1 + random.nextInt(5);
                            for (int b = 0; b < size; b++) {
                                batch.add(entity(text(random, 1 + random.nextInt(3)), "w-" + (worker % 3),
                                        text(random, random.nextInt(20))));
                            }
                            mine.addAll(batch);
                            postgres.entityNodeOps().saveBulk(batch);
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> worker : workers) {
                worker.get();
            }
        } finally {
            pool.shutdownNow();
        }
        postgres.graphOps().clearData(Collections.singletonList("w-0"));

        try (Connection connection = TestDatabase.dataSource().getConnection();
                Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery("SELECT (SELECT ARRAY[sum(docs1), sum(docs2), sum(length1), "
                        + "sum(length2)]::bigint[] FROM \"" + schema + "\".search_statistics "
                        + "WHERE table_name = 'entities'), "
                        + "(SELECT ARRAY[count(*) FILTER (WHERE search_lengths[1] > 0), "
                        + "count(*) FILTER (WHERE search_lengths[2] > 0), coalesce(sum(search_lengths[1]), 0), "
                        + "coalesce(sum(search_lengths[2]), 0)]::bigint[] FROM \"" + schema + "\".entities)")) {
            assertTrue(row.next());
            Object[] kept = (Object[]) row.getArray(1).getArray();
            Object[] counted = (Object[]) row.getArray(2).getArray();
            assertArrayEquals(counted, kept);
            assertTrue(((Number) counted[0]).longValue() > 0);
        }
    }

    @Test
    void buildUpgradesTablesFromBeforeBm25Ranking() {
        PostgresDriver postgres = create(options());
        List<EntityNode> records = Arrays.asList(
                entity("Alice", GROUP, "Alice works at Acme", null, "a-1"),
                entity("Acme", GROUP, "acme acme", null, "a-2"),
                entity("Bob", GROUP, "Bob knows Alice", null, "a-3"));

        // The schema as an earlier version left it: a generated tsvector, no term columns, no statistics.
        String entities = "\"" + schema + "\".entities";
        StringBuilder sql = new StringBuilder("DROP TABLE \"" + schema + "\".search_statistics; ");
        for (String op : Arrays.asList("insert", "update", "delete")) {
            sql.append("DROP FUNCTION \"").append(schema).append("\".search_statistics_").append(op)
                    .append("() CASCADE; ");
        }
        sql.append("ALTER TABLE ").append(entities)
                .append(" DROP COLUMN search_terms, DROP COLUMN search_keys, DROP COLUMN search_lengths, ")
                .append("ADD COLUMN search_vector tsvector GENERATED ALWAYS AS (to_tsvector(text_search_config, ")
                .append("coalesce(name, '') || ' ' || coalesce(summary, ''))) STORED; ")
                .append("CREATE INDEX ix_entities_search_vector ON ").append(entities).append(" USING gin (search_vector); ");
        for (EntityNode r : records) {
            sql.append("INSERT INTO ").append(entities)
                    .append(" (uuid, group_id, name, labels, created_at, summary, attributes) VALUES ('")
                    .append(r.getUuid()).append("', '").append(r.getGroupId()).append("', '").append(r.getName())
                    .append("', ARRAY['Entity'], now(), '").append(r.getSummary()).append("', '{}'); ");
        }
        TestDatabase.execute(sql.toString());

        postgres.graphOps().buildIndicesAndConstraints(false);

        InMemoryGraphDriver memory = new InMemoryGraphDriver();
        memory.entityNodeOps().saveBulk(records);
        for (String query : Arrays.asList("alice", "acme", "alice acme bob")) {
            List<String> expected = nodeIds(memory.searchOps().nodeFulltextSearch(query, SearchFilters.NONE,
                    Collections.singletonList(GROUP), 10));
            assertFalse(expected.isEmpty());
            // A fresh driver, as after an application upgrade.
            PostgresDriver upgraded = new PostgresDriver(TestDatabase.dataSource(), options().build());
            assertEquals(expected, nodeIds(upgraded.searchOps().nodeFulltextSearch(query, SearchFilters.NONE,
                    Collections.singletonList(GROUP), 10)));
        }

        assertEquals(0L, TestDatabase.scalarLong("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_schema = ? AND column_name = 'search_vector'", schema));
    }

    @Test
    void searchWithoutTheStatisticsTriggersSaysHowToAddThem() {
        PostgresDriver postgres = create(options());
        postgres.entityNodeOps().save(entity("Alice"));
        TestDatabase.execute("DROP TRIGGER graphiti_search_statistics_insert ON \"" + schema + "\".entities");

        PostgresDriver fresh = new PostgresDriver(TestDatabase.dataSource(), options().build());
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> fresh.searchOps().nodeFulltextSearch("alice", SearchFilters.NONE,
                        Collections.singletonList(GROUP), 10));
        assertTrue(error.getMessage().contains("GraphitiSchemaSql.searchStatistics"), error.getMessage());

        // The script a migration would run puts them back, and may run any number of times.
        TestDatabase.execute(GraphitiSchemaSql.searchStatistics(options().build()));
        TestDatabase.execute(GraphitiSchemaSql.searchStatistics(options().build()));
        PostgresDriver repaired = new PostgresDriver(TestDatabase.dataSource(), options().build());
        assertEquals(1, repaired.searchOps().nodeFulltextSearch("alice", SearchFilters.NONE,
                Collections.singletonList(GROUP), 10).size());
        assertEquals(1L, TestDatabase.scalarLong("SELECT sum(docs1)::bigint FROM \"" + schema
                + "\".search_statistics WHERE table_name = 'entities'"));
    }

    @Test
    void languageConfigurationsRankWithBm25OverTheirLexemes() {
        PostgresDriver postgres = create(options().textSearchConfigs(Collections.singletonMap("en", "english")));
        EntityNode once = entity("Runner", "en", "She runs every morning before work and after lunch.", null, "r-1");
        EntityNode twice = entity("Runner", "en", "Running daily; she ran and runs.", null, "r-2");
        EntityNode stopWords = entity("The", "en", "the of and the", null, "r-3");
        postgres.entityNodeOps().saveBulk(Arrays.asList(once, twice, stopWords));

        // "running" and "runs" share the stem "run"; the shorter summary with more of them ranks first.
        assertEquals(Arrays.asList("r-2", "r-1"), nodeIds(postgres.searchOps().nodeFulltextSearch("running",
                SearchFilters.NONE, Collections.singletonList("en"), 10)));
        // Stop words are not indexed, so they match nothing.
        assertTrue(postgres.searchOps().nodeFulltextSearch("the and", SearchFilters.NONE,
                Collections.singletonList("en"), 10).isEmpty());
        assertEquals(0L, TestDatabase.scalarLong("SELECT search_lengths[2] FROM \"" + schema
                + "\".entities WHERE uuid = 'r-3'"));
    }

    /** The full-text columns are graphiti-net's: packed frequencies, field-qualified keys and lengths. */
    @Test
    void fullTextColumnsHaveGraphitiNetsFormat() throws Exception {
        PostgresDriver postgres = create(options());
        postgres.entityNodeOps().save(entity("Alice Alice", GROUP, "alice met Bob", null, "x-1"));

        try (Connection connection = TestDatabase.dataSource().getConnection();
                Statement statement = connection.createStatement();
                ResultSet row = statement.executeQuery("SELECT search_terms::text, search_keys, search_lengths, "
                        + "text_search_config::text FROM \"" + schema + "\".entities")) {
            assertTrue(row.next());
            // alice: 2 in field 0, 1 in field 1 = 2 | 1 << 20.
            assertEquals("{\"bob\": 1048576, \"met\": 1048576, \"alice\": 1048578}", row.getString(1));
            Array keys = row.getArray(2);
            assertArrayEquals(new Object[] {"0:alice", "1:alice", "1:met", "1:bob"}, (Object[]) keys.getArray());
            assertArrayEquals(new Object[] {2, 3}, (Object[]) row.getArray(3).getArray());
            assertEquals("simple", row.getString(4));
        }
    }

    // ----- helpers -----

    private static void both(GraphDriver a, GraphDriver b, Consumer<GraphDriver> write) {
        write.accept(a);
        write.accept(b);
    }

    /** Zipf-distributed words from the vocabulary: a few very common, most rare. */
    private static String text(Random random, int words) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < words; i++) {
            int index = (int) Math.floor(Math.pow(VOCABULARY.length, random.nextDouble())) - 1;
            result.add(VOCABULARY[Math.min(VOCABULARY.length - 1, index)]);
        }
        return String.join(" ", result);
    }

    private static String[] makeVocabulary(int size) {
        Random random = new Random(3);
        String[] words = new String[size];
        for (int i = 0; i < size; i++) {
            int length = 3 + random.nextInt(6);
            StringBuilder sb = new StringBuilder();
            for (int c = 0; c < length; c++) {
                sb.append((char) ('a' + random.nextInt(26)));
            }
            words[i] = sb.append(i).toString();
        }
        return words;
    }
}
