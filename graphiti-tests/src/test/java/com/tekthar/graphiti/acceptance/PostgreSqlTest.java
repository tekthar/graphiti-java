// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Acceptance.Tests/PostgreSqlTests.cs (no upstream counterpart).
// graphiti-net's ModelBuilder (EF Core) criterion maps to GraphitiSchemaSql: graphiti-java has no ORM, so a host that
// manages its own schema runs the graph DDL from its migration tool.

package com.tekthar.graphiti.acceptance;

import static com.tekthar.graphiti.acceptance.Fakes.list;
import static com.tekthar.graphiti.acceptance.Support.JAN;
import static com.tekthar.graphiti.acceptance.Support.KEYWORD_ONLY;
import static com.tekthar.graphiti.acceptance.Support.add;
import static com.tekthar.graphiti.acceptance.Support.any;
import static com.tekthar.graphiti.acceptance.Support.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.AdvancedSearchOptions;
import com.tekthar.graphiti.SearchOptions;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedEpisode;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedFact;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedLlm;
import com.tekthar.graphiti.driver.postgresql.GraphitiSchemaSql;
import com.tekthar.graphiti.driver.postgresql.PostgresDriver;
import com.tekthar.graphiti.driver.postgresql.PostgresGraphOptions;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.search.SearchResults;
import com.tekthar.graphiti.testsupport.TestPostgres;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Criteria of tekthar/graphiti-net#1 that only concern PostgreSQL storage (the in-process drivers have no tables of
 * their own naming and one keyword analyzer).
 */
class PostgreSqlTest {
    private static final ScriptedEpisode ALICE_ACME = new ScriptedEpisode("Alice works at Acme.",
            list("Alice", "Acme"), new ScriptedFact("Alice", "WORKS_AT", "Acme", "Alice works at Acme."));

    private static final ScriptedEpisode ARABIC = new ScriptedEpisode("تعمل سارة في شركة النور للبرمجيات في القاهرة.",
            list("سارة", "شركة النور", "القاهرة"),
            new ScriptedFact("سارة", "WORKS_AT", "شركة النور", "سارة تعمل في شركة النور."));

    @Test
    void theSchemaSqlTakesASchemaNameAndTablePrefix() throws SQLException {
        TestPostgres.skipIfUnavailable();
        String schema = TestPostgres.newSchema("acc_");
        String prefix = "abp_graph_";
        PostgresGraphOptions options = Harness.options(schema, null, prefix);

        try {
            // The host's own migration creates the graph tables from the same options as the driver's.
            String script = GraphitiSchemaSql.createSchemaScript(options);
            assertTrue(script.contains("CREATE TABLE IF NOT EXISTS \"" + schema + "\".\"" + prefix + "entities\""),
                    script);
            try (Connection connection = TestPostgres.dataSource().getConnection();
                    Statement statement = connection.createStatement()) {
                for (String sql : GraphitiSchemaSql.createSchema(options)) {
                    statement.execute(sql);
                }
            }
            List<String> tables = TestPostgres.strings(
                    "SELECT table_name::text FROM information_schema.tables WHERE table_schema = ?", schema);
            assertTrue(tables.contains(prefix + "entities"), tables.toString());
            assertTrue(tables.contains(prefix + "episodes"), tables.toString());
            for (String table : tables) {
                assertTrue(table.startsWith(prefix), table);
            }

            PostgresDriver driver = new PostgresDriver(TestPostgres.dataSource(), options);
            try (Harness h = Harness.create(driver, new ScriptedLlm(ALICE_ACME), null, null, schema, null)) {
                String group = Harness.newGroup();

                add(h, group, ALICE_ACME.body, JAN);
                EntityEdge fact = single(h.graphiti.search("Alice works at Acme",
                        SearchOptions.builder().groupIds(list(group)).build()).join());
                assertEquals("Alice works at Acme.", fact.getFact());

                // Building indices again (the driver's own schema build) adds nothing unprefixed.
                for (String table : TestPostgres.strings(
                        "SELECT table_name::text FROM information_schema.tables WHERE table_schema = ?", schema)) {
                    assertTrue(table.startsWith(prefix), table);
                }
            }
        } finally {
            TestPostgres.dropSchema(schema);
        }
    }

    @Test
    void keywordSearchLanguageIsSetPerGroup() {
        TestPostgres.skipIfUnavailable();
        String arabicGroup = Harness.newGroup();
        String simpleGroup = Harness.newGroup();
        Map<String, String> configs = new TreeMap<>();
        configs.put(arabicGroup, "arabic");
        try (Harness h = Harness.create(Harness.POSTGRESQL, new ScriptedLlm(ARABIC), null, null, configs)) {
            add(h, arabicGroup, ARABIC.body, JAN);
            add(h, simpleGroup, ARABIC.body, JAN);

            // "الشركة" (the company) is "شركة" with the article: the arabic configuration stems both to one lexeme,
            // the default simple configuration does not.
            SearchResults results = h.graphiti.search("الشركة", KEYWORD_ONLY,
                    AdvancedSearchOptions.builder().groupIds(list(arabicGroup, simpleGroup)).build()).join();

            assertTrue(any(results.getEdges(),
                    e -> e.getGroupId().equals(arabicGroup) && e.getFact().equals("سارة تعمل في شركة النور.")));
            assertFalse(any(results.getEdges(), e -> e.getGroupId().equals(simpleGroup)));
            assertTrue(any(results.getEpisodes(), e -> e.getGroupId().equals(arabicGroup)));
            assertFalse(any(results.getEpisodes(), e -> e.getGroupId().equals(simpleGroup)));

            List<String> stored = TestPostgres.strings("SELECT DISTINCT group_id || '=' || text_search_config::text FROM \""
                    + h.schema + "\".entity_edges");
            assertEquals(new HashSet<>(Arrays.asList(arabicGroup + "=arabic", simpleGroup + "=simple")),
                    new HashSet<>(stored));
        }
    }
}
