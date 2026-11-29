// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/PostgresDriverTests.cs (no upstream counterpart),
// with graphiti-java's additions: host-run DDL, concurrent schema builds, the table layout shared with graphiti-net
// and host connections in manual-commit mode.

package com.tekthar.graphiti.driver.postgresql;

import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.GROUP;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.entity;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.episode;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.fact;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.mention;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** PostgreSQL-specific behaviour: schema creation, host-run DDL, transactions and options. */
class PostgresDriverTest {
    private final String schema = TestDatabase.newSchema();
    private final List<String> otherSchemas = new ArrayList<>();

    @BeforeEach
    void requireDatabase() {
        Assumptions.assumeTrue(TestDatabase.skipReason() == null, TestDatabase.skipReason());
    }

    @AfterEach
    void dropSchemas() {
        if (TestDatabase.skipReason() == null) {
            TestDatabase.dropSchema(schema);
            for (String other : otherSchemas) {
                TestDatabase.dropSchema(other);
            }
        }
    }

    private PostgresGraphOptions options() {
        return PostgresGraphOptions.builder().schema(schema).embeddingDimension(4).build();
    }

    private PostgresDriver driver(PostgresGraphOptions options) {
        return new PostgresDriver(TestDatabase.dataSource(), options);
    }

    private static List<String> strings(String sql, Object... params) {
        return TestDatabase.column(sql, params).stream().map(String::valueOf).collect(Collectors.toList());
    }

    @Test
    void buildCreatesTablesVectorColumnsAndIndexesOnAnEmptyDatabase() {
        PostgresDriver driver = driver(options().toBuilder().embeddingDimension(6).build());

        driver.graphOps().buildIndicesAndConstraints(false);
        driver.graphOps().buildIndicesAndConstraints(false);

        assertEquals(Arrays.asList("communities", "community_edges", "entities", "entity_edges", "episodes",
                "episodic_edges", "has_episode_edges", "next_episode_edges", "sagas", "search_statistics"),
                strings("SELECT table_name::text FROM information_schema.tables WHERE table_schema = ? ORDER BY 1",
                        schema));

        List<String> indexes = strings("SELECT indexdef FROM pg_indexes WHERE schemaname = ?", schema);
        assertEquals(3, indexes.stream()
                .filter(i -> i.contains("USING hnsw") && i.contains("vector_cosine_ops")).count());
        assertEquals(4, indexes.stream().filter(i -> i.contains("USING gin (search_keys)")).count());
        assertEquals(9, indexes.stream().filter(i -> i.contains("UNIQUE INDEX pk_")).count());

        assertEquals(Collections.singletonList("vector(6)"), strings(
                "SELECT format_type(atttypid, atttypmod) FROM pg_attribute "
                        + "WHERE attrelid = (? || '.entities')::regclass AND attname = 'name_embedding'",
                schema));

        List<String> expected = new ArrayList<>();
        for (String t : Arrays.asList("communities", "entities", "entity_edges", "episodes")) {
            expected.add(t + ".search_keys _text");
            expected.add(t + ".search_lengths _int4");
            expected.add(t + ".search_terms jsonb");
        }
        assertEquals(expected, strings(
                "SELECT table_name::text || '.' || column_name::text || ' ' || udt_name::text "
                        + "FROM information_schema.columns WHERE table_schema = ? AND column_name LIKE 'search\\_%' "
                        + "ORDER BY 1",
                schema));
    }

    /**
     * The table layout graphiti-net's EF Core model gives (column names, types, nullability, collations, defaults and
     * index definitions), so a database can be shared between the two ports.
     */
    @Test
    void tableLayoutIsGraphitiNets() {
        driver(options()).graphOps().buildIndicesAndConstraints(false);

        List<String> columns = strings("SELECT c.table_name::text || '.' || c.column_name::text || ' ' "
                + "|| format_type(a.atttypid, a.atttypmod) || CASE WHEN a.attnotnull THEN ' NOT NULL' ELSE '' END "
                + "|| coalesce(' COLLATE ' || c.collation_name::text, '') "
                + "|| coalesce(' DEFAULT ' || c.column_default::text, '') "
                + "FROM information_schema.columns c "
                + "JOIN pg_attribute a ON a.attrelid = (quote_ident(c.table_schema) || '.' || quote_ident(c.table_name))"
                + "::regclass AND a.attname = c.column_name "
                + "WHERE c.table_schema = ? AND c.table_name <> 'search_statistics' ORDER BY 1", schema);
        String ts = "timestamp with time zone";
        List<String> expected = new ArrayList<>();
        for (String t : Arrays.asList("communities", "entities", "episodes", "sagas")) {
            expected.add(t + ".created_at " + ts + " NOT NULL");
            expected.add(t + ".group_id text NOT NULL");
            expected.add(t + ".labels text[] NOT NULL");
            expected.add(t + ".name text NOT NULL");
            expected.add(t + ".uuid text NOT NULL COLLATE C");
        }
        for (String t : Arrays.asList("community_edges", "entity_edges", "episodic_edges", "has_episode_edges",
                "next_episode_edges")) {
            expected.add(t + ".created_at " + ts + " NOT NULL");
            expected.add(t + ".group_id text NOT NULL");
            expected.add(t + ".source_node_uuid text NOT NULL COLLATE C");
            expected.add(t + ".target_node_uuid text NOT NULL COLLATE C");
            expected.add(t + ".uuid text NOT NULL COLLATE C");
        }
        for (String t : Arrays.asList("communities", "entities", "entity_edges", "episodes")) {
            expected.add(t + ".search_keys text[]");
            expected.add(t + ".search_lengths integer[]");
            expected.add(t + ".search_terms jsonb");
            expected.add(t + ".text_search_config regconfig NOT NULL DEFAULT 'simple'::regconfig");
        }
        expected.addAll(Arrays.asList(
                "communities.name_embedding vector(4)",
                "communities.summary text NOT NULL",
                "entities.attributes jsonb NOT NULL",
                "entities.name_embedding vector(4)",
                "entities.summary text NOT NULL",
                "entity_edges.attributes jsonb NOT NULL",
                "entity_edges.episodes text[] NOT NULL",
                "entity_edges.expired_at " + ts,
                "entity_edges.fact text NOT NULL",
                "entity_edges.fact_embedding vector(4)",
                "entity_edges.invalid_at " + ts,
                "entity_edges.name text NOT NULL",
                "entity_edges.reference_time " + ts,
                "entity_edges.valid_at " + ts,
                "episodes.content text NOT NULL",
                "episodes.entity_edges text[] NOT NULL",
                "episodes.episode_metadata jsonb",
                "episodes.source text NOT NULL",
                "episodes.source_description text NOT NULL",
                "episodes.valid_at " + ts + " NOT NULL",
                "sagas.first_episode_uuid text COLLATE C",
                "sagas.last_episode_uuid text COLLATE C",
                "sagas.last_summarized_at " + ts,
                "sagas.last_summarized_episode_valid_at " + ts,
                "sagas.summary text NOT NULL"));
        Collections.sort(expected);
        List<String> sorted = new ArrayList<>(columns);
        Collections.sort(sorted);
        assertEquals(expected, sorted);

        String q = "\"" + schema + "\".";
        List<String> indexes = strings("SELECT indexdef FROM pg_indexes WHERE schemaname = ? "
                + "AND tablename = 'entity_edges' ORDER BY indexname", schema);
        assertEquals(Arrays.asList(
                "CREATE INDEX ix_entity_edges_created_at ON " + q + "entity_edges USING btree (created_at)",
                "CREATE INDEX ix_entity_edges_expired_at ON " + q + "entity_edges USING btree (expired_at)",
                "CREATE INDEX ix_entity_edges_fact_embedding ON " + q
                        + "entity_edges USING hnsw (fact_embedding vector_cosine_ops)",
                "CREATE INDEX ix_entity_edges_group_id ON " + q + "entity_edges USING btree (group_id)",
                "CREATE INDEX ix_entity_edges_invalid_at ON " + q + "entity_edges USING btree (invalid_at)",
                "CREATE INDEX ix_entity_edges_name ON " + q + "entity_edges USING btree (name)",
                "CREATE INDEX ix_entity_edges_search_keys ON " + q + "entity_edges USING gin (search_keys)",
                "CREATE INDEX ix_entity_edges_source_target ON " + q
                        + "entity_edges USING btree (source_node_uuid, target_node_uuid)",
                "CREATE INDEX ix_entity_edges_target ON " + q + "entity_edges USING btree (target_node_uuid)",
                "CREATE INDEX ix_entity_edges_valid_at ON " + q + "entity_edges USING btree (valid_at)",
                "CREATE UNIQUE INDEX pk_entity_edges ON " + q + "entity_edges USING btree (uuid)"),
                indexes.stream().map(i -> i.replace(schema + ".", q)).collect(Collectors.toList()));
        assertEquals(Arrays.asList("ix_entities_attributes", "ix_entities_created_at", "ix_entities_group_id",
                "ix_entities_group_id_name", "ix_entities_labels", "ix_entities_name_embedding",
                "ix_entities_search_keys", "pk_entities"),
                strings("SELECT indexname::text FROM pg_indexes WHERE schemaname = ? AND tablename = 'entities' "
                        + "ORDER BY 1", schema));
    }

    @Test
    void buildRecreatesADroppedTableWithoutTouchingTheOthers() {
        PostgresDriver driver = driver(options());
        driver.graphOps().buildIndicesAndConstraints(false);
        driver.entityNodeOps().save(entity("kept"));
        TestDatabase.execute("DROP TABLE \"" + schema + "\".community_edges");
        TestDatabase.execute("DROP INDEX \"" + schema + "\".ix_entities_attributes");

        driver.graphOps().buildIndicesAndConstraints(false);

        // A missing index on an existing table (as after an upgrade that adds one) is created too.
        assertEquals(1, strings("SELECT indexname::text FROM pg_indexes WHERE schemaname = ? "
                + "AND indexname = 'ix_entities_attributes'", schema).size());
        assertTrue(driver.communityEdgeOps().getByGroupIds(Collections.singletonList(GROUP)).isEmpty());
        assertEquals(1, driver.entityNodeOps().getByGroupIds(Collections.singletonList(GROUP)).size());
    }

    @Test
    void deleteExistingDropsTheData() {
        PostgresDriver driver = driver(options());
        driver.graphOps().buildIndicesAndConstraints(false);
        driver.entityNodeOps().save(entity("gone"));

        driver.graphOps().buildIndicesAndConstraints(true);

        assertTrue(driver.entityNodeOps().getByGroupIds(Collections.singletonList(GROUP)).isEmpty());
        assertTrue(driver.searchOps().nodeFulltextSearch("gone", SearchFilters.NONE, null, 10).isEmpty());
        assertEquals(0L, TestDatabase.scalarLong("SELECT coalesce(sum(docs1), 0) FROM \"" + schema
                + "\".search_statistics WHERE table_name = 'entities'"));
    }

    @Test
    void bulkIngestionIsOneTransaction() {
        PostgresDriver driver = driver(options());
        driver.graphOps().buildIndicesAndConstraints(false);
        EpisodicNode episode = episode("Alice met Bob", GROUP);
        EntityNode alice = entity("Alice", GROUP, "", new float[] {1, 0, 0, 0}, null);
        EntityNode bob = entity("Bob");
        EntityEdge badFact = fact(alice, bob, "related", "RELATES_TO", new float[] {1, 2, 3}, null);

        PostgresDriverException error = assertThrows(PostgresDriverException.class,
                () -> driver.addNodesAndEdgesBulk(Collections.singletonList(episode),
                        Collections.singletonList(mention(episode, alice)), Arrays.asList(alice, bob),
                        Collections.singletonList(badFact)));

        assertTrue(error.getSqlState() != null);
        assertEquals(0, TestDatabase.count(schema, "episodes"));
        assertEquals(0, TestDatabase.count(schema, "entities"));
        assertEquals(0, TestDatabase.count(schema, "episodic_edges"));
    }

    /** A host that owns its migrations (Flyway, Liquibase, an upgrade task) runs the DDL itself. */
    @Test
    void schemaSqlRunByAHostMigrationGivesTheSameWorkingSchema() throws Exception {
        PostgresGraphOptions options = options().toBuilder().tablePrefix("AO_1A2B3C_").build();
        for (int run = 0; run < 2; run++) {
            try (Connection connection = TestDatabase.dataSource().getConnection()) {
                connection.setAutoCommit(false);
                try (Statement statement = connection.createStatement()) {
                    for (String sql : GraphitiSchemaSql.createSchema(options)) {
                        statement.execute(sql);
                    }
                }
                connection.commit();
            }
        }
        // The one-script form runs too (idempotent).
        TestDatabase.execute(GraphitiSchemaSql.createSchemaScript(options));

        PostgresDriver driver = driver(options);
        EntityNode alice = entity("Alice", GROUP, "engineer at Acme", new float[] {1, 0, 0, 0}, null);
        driver.entityNodeOps().save(alice);
        assertEquals(Collections.singletonList(alice.getUuid()), GraphBuilders.nodeIds(
                driver.searchOps().nodeFulltextSearch("acme", SearchFilters.NONE, Collections.singletonList(GROUP),
                        10)));
        assertEquals(1, driver.searchOps().nodeSimilaritySearch(new float[] {1, 0, 0, 0}, SearchFilters.NONE,
                Collections.singletonList(GROUP), 10, 0.5).size());

        // The same tables and indexes as buildIndicesAndConstraints makes.
        String built = TestDatabase.newSchema();
        otherSchemas.add(built);
        driver(options.toBuilder().schema(built).build()).graphOps().buildIndicesAndConstraints(false);
        assertEquals(layout(built), layout(schema));

        for (String sql : GraphitiSchemaSql.dropTables(options)) {
            TestDatabase.execute(sql);
        }
        assertEquals(0, strings("SELECT table_name::text FROM information_schema.tables WHERE table_schema = ?",
                schema).size());
    }

    private static List<String> layout(String schema) {
        List<String> layout = new ArrayList<>(strings(
                "SELECT table_name::text || '.' || column_name::text || ' ' || udt_name::text || ' ' || is_nullable "
                        + "FROM information_schema.columns WHERE table_schema = ? ORDER BY 1", schema));
        layout.addAll(strings("SELECT replace(indexdef, ?, '') FROM pg_indexes WHERE schemaname = ? ORDER BY 1",
                schema, schema));
        layout.addAll(strings("SELECT c.relname::text || ' ' || t.tgname::text FROM pg_trigger t "
                + "JOIN pg_class c ON c.oid = t.tgrelid JOIN pg_namespace s ON s.oid = c.relnamespace "
                + "WHERE s.nspname = ? AND NOT t.tgisinternal ORDER BY 1", schema));
        return layout;
    }

    /** Several application instances building the schema at start-up, on one schema and on several. */
    @Test
    void concurrentSchemaBuildsDoNotRace() throws Exception {
        String second = TestDatabase.newSchema();
        otherSchemas.add(second);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                String target = i % 2 == 0 ? schema : second;
                Callable<Object> build = () -> {
                    start.await();
                    driver(options().toBuilder().schema(target).build()).graphOps()
                            .buildIndicesAndConstraints(false);
                    return null;
                };
                results.add(pool.submit(build));
            }
            start.countDown();
            for (Future<Object> result : results) {
                result.get();
            }
        } finally {
            pool.shutdownNow();
        }

        for (String s : Arrays.asList(schema, second)) {
            assertEquals(10, strings("SELECT table_name::text FROM information_schema.tables WHERE table_schema = ?",
                    s).size());
            PostgresDriver driver = driver(options().toBuilder().schema(s).build());
            driver.entityNodeOps().save(entity("Alice"));
            assertEquals(1, driver.searchOps().nodeFulltextSearch("alice", SearchFilters.NONE,
                    Collections.singletonList(GROUP), 10).size());
        }
    }

    /** A host pool may hand out connections with auto-commit off; the driver commits its own work. */
    @Test
    void connectionsInManualCommitModeAreCommitted() {
        DataSource base = TestDatabase.dataSource();
        DataSource manual = (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {DataSource.class}, (proxy, method, args) -> {
                    try {
                        Object result = method.invoke(base, args);
                        if (result instanceof Connection) {
                            ((Connection) result).setAutoCommit(false);
                        }
                        return result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        PostgresDriver driver = new PostgresDriver(manual, options());
        driver.graphOps().buildIndicesAndConstraints(false);
        EntityNode alice = entity("Alice");

        driver.entityNodeOps().save(alice);
        driver.entityNodeOps().getByUuid(alice.getUuid());

        // Visible to another connection: committed.
        assertEquals(1, TestDatabase.count(schema, "entities"));
        assertEquals(1, driver.searchOps().nodeFulltextSearch("alice", SearchFilters.NONE,
                Collections.singletonList(GROUP), 10).size());
    }
}
