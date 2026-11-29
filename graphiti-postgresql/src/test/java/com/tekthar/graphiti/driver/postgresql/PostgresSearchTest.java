// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/PostgresSearchTests.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.GROUP;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.entity;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.episode;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.fact;
import static com.tekthar.graphiti.driver.postgresql.GraphBuilders.nodeIds;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * PostgreSQL-specific search and storage behaviour beyond the shared conformance suite: per-group text search
 * languages, table prefixes, hostile full-text input, bulk saves and time zones.
 */
class PostgresSearchTest {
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

    private PostgresDriver create(PostgresGraphOptions.Builder options) {
        PostgresDriver driver = new PostgresDriver(TestDatabase.dataSource(),
                options.schema(schema).embeddingDimension(4).build());
        driver.graphOps().buildIndicesAndConstraints(false);
        return driver;
    }

    private static List<String> groups(String... groups) {
        return Arrays.asList(groups);
    }

    @Test
    void arabicRecordsAreFoundWithTheArabicConfiguration() {
        PostgresDriver driver = create(PostgresGraphOptions.builder()
                .textSearchConfigs(Collections.singletonMap("tenant-ar", "arabic")));
        String group = "tenant-ar";
        EntityNode engineers = entity("المهندسون", group, "المهندسون يعملون في المشاريع");
        EntityNode company = entity("الشركة", group, "شركة برمجيات");
        driver.entityNodeOps().saveBulk(Arrays.asList(engineers, company));
        driver.entityEdgeOps().save(fact(engineers, company, "المهندسون يعملون في الشركة", "WORKS_AT"));
        driver.episodeNodeOps().save(episode("المهندسون يعملون في المشاريع الكبيرة", group));

        // "مهندس" (engineer), "يعمل" (works) and "الكبير" (the big) only match through Arabic stemming.
        assertEquals(Collections.singletonList(engineers.getUuid()),
                nodeIds(driver.searchOps().nodeFulltextSearch("مهندس", SearchFilters.NONE, groups(group), 10)));
        assertEquals(1, driver.searchOps().edgeFulltextSearch("يعمل", SearchFilters.NONE, groups(group), 10).size());
        assertEquals(1,
                driver.searchOps().episodeFulltextSearch("الكبير", SearchFilters.NONE, groups(group), 10).size());
    }

    @Test
    void groupsWithDifferentConfigurationsEachSearchCorrectly() {
        PostgresDriver driver = create(PostgresGraphOptions.builder()
                .defaultTextSearchConfig("simple")
                .textSearchConfigSelector(group -> group.startsWith("en-") ? "english" : null)
                .textSearchConfigs(Collections.singletonMap("ar-1", "arabic")));
        EntityNode english = entity("Runner", "en-1", "She was running marathons");
        EntityNode simple = entity("Runner", "plain-1", "She was running marathons");
        EntityNode arabic = entity("المهندسون", "ar-1", "يعملون");
        driver.entityNodeOps().saveBulk(Arrays.asList(english, simple, arabic));

        // Stemming: "runs" matches "running" in the english group only.
        assertEquals(Collections.singletonList(english.getUuid()), nodeIds(
                driver.searchOps().nodeFulltextSearch("runs", SearchFilters.NONE, groups("en-1", "plain-1"), 10)));
        // An exact word matches in both; each row is matched with its own group's configuration.
        assertEquals(2, driver.searchOps().nodeFulltextSearch("running", SearchFilters.NONE, null, 10).size());
        assertEquals(Collections.singletonList(arabic.getUuid()),
                nodeIds(driver.searchOps().nodeFulltextSearch("مهندس", SearchFilters.NONE, null, 10)));
        assertTrue(driver.searchOps().nodeFulltextSearch("مهندس", SearchFilters.NONE, groups("plain-1"), 10)
                .isEmpty());
    }

    @Test
    void defaultConfigurationIsSimpleWithNoStemming() {
        PostgresDriver driver = create(PostgresGraphOptions.builder());
        driver.entityNodeOps().save(entity("Runner", GROUP, "running"));

        assertTrue(driver.searchOps().nodeFulltextSearch("runs", SearchFilters.NONE, groups(GROUP), 10).isEmpty());
        assertEquals(1, driver.searchOps().nodeFulltextSearch("RUNNING", SearchFilters.NONE, groups(GROUP), 10).size());
        // simple keeps stop words, as Lucene's standard analyzer without a stop list does.
        assertEquals(1,
                driver.searchOps().nodeFulltextSearch("the runner", SearchFilters.NONE, groups(GROUP), 10).size());
    }

    @Test
    void fulltextTreatsOperatorsAndQuotesAsText() {
        PostgresDriver driver = create(PostgresGraphOptions.builder());
        driver.entityNodeOps().save(entity("O'Reilly", GROUP, "publisher of books"));

        assertEquals(1, driver.searchOps().nodeFulltextSearch(
                "O'Reilly & | ! :* <-> ( \\ '; DROP TABLE entities; -- ? {fn now()} $1", SearchFilters.NONE,
                groups(GROUP), 10).size());
        assertEquals(1, driver.searchOps().nodeFulltextSearch("books", SearchFilters.NONE, groups(GROUP), 10).size());
    }

    @Test
    void tablePrefixPutsEveryTableUnderThePrefix() {
        PostgresDriver driver = create(PostgresGraphOptions.builder().tablePrefix("AppGraph_"));
        driver.entityNodeOps().save(entity("Alice"));

        assertEquals(10L, TestDatabase.scalarLong(
                "SELECT count(*) FROM pg_tables WHERE schemaname = ? AND tablename LIKE 'AppGraph\\_%'", schema));
        assertEquals(10L, TestDatabase.scalarLong("SELECT count(*) FROM pg_tables WHERE schemaname = ?", schema));
        assertEquals(0L, TestDatabase.scalarLong(
                "SELECT count(*) FROM pg_indexes WHERE schemaname = ? AND indexname NOT LIKE '%AppGraph\\_%'", schema));
        assertEquals(1, driver.entityNodeOps().getByGroupIds(groups(GROUP)).size());
        assertEquals(1, driver.searchOps().nodeFulltextSearch("alice", SearchFilters.NONE, groups(GROUP), 10).size());
    }

    @Test
    void entitiesAlwaysCarryTheEntityLabel() {
        PostgresDriver driver = create(PostgresGraphOptions.builder());
        EntityNode node = entity("Alice");
        node.setLabels(Collections.singletonList("Person"));
        driver.entityNodeOps().save(node);

        List<String> labels = new ArrayList<>(driver.entityNodeOps().getByUuid(node.getUuid()).getLabels());
        Collections.sort(labels);

        assertEquals(Arrays.asList("Entity", "Person"), labels);
    }

    @Test
    void saveBulkSpansSeveralBatchesAndKeepsTheLastDuplicate() {
        PostgresDriver driver = create(PostgresGraphOptions.builder().bulkBatchSize(100));
        List<EntityNode> nodes = new ArrayList<>();
        for (int i = 0; i < 1203; i++) {
            nodes.add(entity("n" + i, GROUP, "", new float[] {i, 1, 0, 0}, null));
        }
        EntityNode duplicate = entity("renamed", GROUP, "", null, nodes.get(0).getUuid());
        List<EntityNode> all = new ArrayList<>(nodes);
        all.add(duplicate);

        driver.entityNodeOps().saveBulk(all);

        assertEquals(1203, driver.entityNodeOps().getByGroupIds(groups(GROUP)).size());
        assertEquals("renamed", driver.entityNodeOps().getByUuid(nodes.get(0).getUuid()).getName());
        assertEquals(1, driver.searchOps().nodeFulltextSearch("renamed", SearchFilters.NONE, groups(GROUP), 10).size());
        assertTrue(driver.searchOps().nodeFulltextSearch("n0", SearchFilters.NONE, groups(GROUP), 10).isEmpty());
    }

    @Test
    void timesWithOffsetsComeBackAsTheSameInstantInUtc() {
        PostgresDriver driver = create(PostgresGraphOptions.builder());
        OffsetDateTime local = OffsetDateTime.of(2025, 3, 4, 10, 30, 0, 123_456_000, ZoneOffset.ofHours(2));
        EpisodicNode ep = new EpisodicNode("ep", GROUP, EpisodeType.JSON, "crm", "{}", local);
        ep.setCreatedAt(local);
        driver.episodeNodeOps().save(ep);

        EpisodicNode loaded = driver.episodeNodeOps().getByUuid(ep.getUuid());

        assertEquals(local.toInstant(), loaded.getValidAt().toInstant());
        assertEquals(ZoneOffset.UTC, loaded.getValidAt().getOffset());
    }

    @Test
    void vectorsRoundTripExactly() {
        PostgresDriver driver = create(PostgresGraphOptions.builder());
        float[] vector = {0.1f, -1.0e-7f, 3.4028235e38f, 1.17549435e-38f};
        EntityNode node = entity("Alice", GROUP, "", vector, null);
        driver.entityNodeOps().save(node);

        EntityNode loaded = driver.entityNodeOps().getByUuid(node.getUuid());
        driver.entityNodeOps().loadEmbeddings(loaded);

        assertTrue(Arrays.equals(vector, loaded.getNameEmbedding()));
    }

    @Test
    void attributeValuesAreStoredAsJsonAndFilteredInSql() {
        PostgresDriver driver = create(PostgresGraphOptions.builder());
        EntityNode node = entity("Alice");
        node.setAttributes(Map.of("age", 30, "name", "Ünïcødé \"quoted\"", "nested", Map.of("list", List.of(1, 2.5))));
        driver.entityNodeOps().save(node);

        Map<String, Object> attributes = driver.entityNodeOps().getByUuid(node.getUuid()).getAttributes();

        assertEquals(30L, attributes.get("age"));
        assertEquals("Ünïcødé \"quoted\"", attributes.get("name"));
        assertEquals(Map.of("list", List.of(1L, 2.5)), attributes.get("nested"));
        assertEquals(1, driver.entityNodeOps().getByAttributeValues(GROUP, Map.of("age", 30.0), null, 10).size());
    }
}
