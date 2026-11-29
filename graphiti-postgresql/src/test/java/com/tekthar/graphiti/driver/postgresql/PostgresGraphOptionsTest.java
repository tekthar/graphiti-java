// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/PostgresDriverTests.cs (Options_are_validated; no
// upstream counterpart). Needs no database.

package com.tekthar.graphiti.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

class PostgresGraphOptionsTest {
    @Test
    void optionsAreValidated() {
        assertThrows(IllegalArgumentException.class, () -> PostgresGraphOptions.builder().schema("a;b").build());
        assertThrows(IllegalArgumentException.class, () -> PostgresGraphOptions.builder().schema("1a").build());
        assertThrows(IllegalArgumentException.class, () -> PostgresGraphOptions.builder().tablePrefix("a-b").build());
        assertThrows(IllegalArgumentException.class,
                () -> PostgresGraphOptions.builder().defaultTextSearchConfig("english'").build());
        assertThrows(IllegalArgumentException.class,
                () -> PostgresGraphOptions.builder().textSearchConfigs(Collections.singletonMap("g", "x y")).build());
        assertThrows(IllegalArgumentException.class,
                () -> PostgresGraphOptions.builder().embeddingDimension(0).build());
        assertThrows(IllegalArgumentException.class, () -> PostgresGraphOptions.builder().bulkBatchSize(0).build());
    }

    @Test
    void textSearchConfigurationIsTheSelectorsThenTheGroupsThenTheDefault() {
        Map<String, String> configs = new HashMap<>();
        configs.put("ar-1", "arabic");
        configs.put("en-1", "german");
        PostgresGraphOptions options = PostgresGraphOptions.builder().defaultTextSearchConfig("pg_catalog.simple")
                .textSearchConfigs(configs).textSearchConfigSelector(g -> g.startsWith("en-") ? "english" : null)
                .build();

        assertEquals("english", options.resolveTextSearchConfig("en-1"));
        assertEquals("arabic", options.resolveTextSearchConfig("ar-1"));
        assertEquals("pg_catalog.simple", options.resolveTextSearchConfig("other"));
        PostgresGraphOptions bad = options.toBuilder().textSearchConfigSelector(g -> "x'; --").build();
        assertThrows(IllegalArgumentException.class, () -> bad.resolveTextSearchConfig("g"));
    }

    @Test
    void driverDefaults() {
        PostgresDriver driver = new PostgresDriver(new PGSimpleDataSource());
        assertEquals("postgresql", driver.getProvider());
        assertEquals("graphiti", driver.getOptions().getSchema());
        assertEquals(1024, driver.getOptions().getEmbeddingDimension());
        assertEquals("simple", driver.getOptions().getDefaultTextSearchConfig());
        assertFalse(driver.getOptions().isApproximateVectorSearch());
    }

    @Test
    void schemaSqlQuotesTheSchemaAndPrefix() {
        PostgresGraphOptions options = PostgresGraphOptions.builder().schema("Host").tablePrefix("AO_1A2B3C_")
                .embeddingDimension(1536).build();
        List<String> statements = GraphitiSchemaSql.createSchema(options);

        assertEquals("CREATE EXTENSION IF NOT EXISTS vector", statements.get(0));
        assertTrue(statements.stream().anyMatch(s -> s.startsWith(
                "CREATE TABLE IF NOT EXISTS \"Host\".\"AO_1A2B3C_entities\" (")
                && s.contains("name_embedding vector(1536)")));
        assertTrue(statements.stream().anyMatch(s -> s.equals("CREATE INDEX IF NOT EXISTS "
                + "\"ix_AO_1A2B3C_entities_name_embedding\" ON \"Host\".\"AO_1A2B3C_entities\" "
                + "USING hnsw (name_embedding vector_cosine_ops)")));
        assertTrue(statements.stream().anyMatch(s -> s.startsWith(
                "CREATE OR REPLACE FUNCTION \"Host\".\"AO_1A2B3C_search_statistics_insert\"()")));
        assertTrue(GraphitiSchemaSql.searchStatistics(options).contains("\"Host\".\"AO_1A2B3C_search_statistics\""));
        assertTrue(GraphitiSchemaSql.createSchemaScript(options).endsWith(";\n"));
    }
}
