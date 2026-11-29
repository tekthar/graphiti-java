// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/Conformance/GraphDriverConformanceTests.Lookups.cs (no
// upstream counterpart).

package com.tekthar.graphiti.driver.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Indexed lookups that deduplication and search depend on: entities by exact name, entities by attribute values, and
 * the episodes mentioning many entities at once. Part of {@link DriverConformanceSuite}.
 */
public abstract class LookupConformance extends RecordConformance {
    @Test
    public void entitiesByNamesMatchExactlyWithinTheGivenGroups() {
        String group = newGroup();
        String otherGroup = newGroup();
        EntityNode alice = entity(group, "Alice Smith");
        EntityNode aliceTwin = entity(group, "Alice Smith");
        EntityNode lower = entity(group, "alice smith");
        EntityNode spaced = entity(group, "Alice Smith ");
        EntityNode bob = entity(group, "Bob");
        EntityNode elsewhere = entity(otherGroup, "Alice Smith");
        save(alice, aliceTwin, lower, spaced, bob, elsewhere);

        List<EntityNode> found = driver().entityNodeOps()
                .getByNames(List.of("Alice Smith", "Bob", "Nobody"), List.of(group));

        assertSameNodes(List.of(alice, aliceTwin, bob), found);
        found.forEach(n -> assertNull(n.getNameEmbedding()));
        assertSameNodes(List.of(alice, aliceTwin, elsewhere),
                driver().entityNodeOps().getByNames(List.of("Alice Smith"), List.of(group, otherGroup)));
        assertTrue(driver().entityNodeOps().getByNames(List.of(), List.of(group)).isEmpty());
        assertTrue(driver().entityNodeOps().getByNames(List.of("Alice Smith"), List.of()).isEmpty());
    }

    @Test
    public void entitiesByAttributeValuesMatchEveryValueInOneGroup() {
        String group = newGroup();
        String otherGroup = newGroup();
        OffsetDateTime created = day(3);
        EntityNode acme = entity(group, "Acme", n -> {
            n.setLabels(List.of("Company"));
            n.setAttributes(map("ticker", "ACME", "employees", 50L));
            n.setCreatedAt(created);
        });
        EntityNode acmeLater = entity(group, "Acme Inc", n -> {
            n.setLabels(List.of("Company"));
            n.setAttributes(map("ticker", "ACME", "employees", 50L, "listed", true));
            n.setCreatedAt(created.plusHours(1));
        });
        EntityNode otherTicker = entity(group, "Initech", n -> {
            n.setLabels(List.of("Company"));
            n.setAttributes(map("ticker", "INTC"));
        });
        EntityNode person = entity(group, "Acme Person", n -> {
            n.setLabels(List.of("Person"));
            n.setAttributes(map("ticker", "ACME"));
        });
        EntityNode caseDiffers = entity(group, "acme", n -> {
            n.setLabels(List.of("Company"));
            n.setAttributes(map("ticker", "acme"));
        });
        EntityNode noTicker = entity(group, "Nameless", n -> n.setLabels(List.of("Company")));
        EntityNode elsewhere = entity(otherGroup, "Acme", n -> {
            n.setLabels(List.of("Company"));
            n.setAttributes(map("ticker", "ACME"));
        });
        save(acme, acmeLater, otherTicker, person, caseDiffers, noTicker, elsewhere);

        List<EntityNode> byTicker = find(group, map("ticker", "ACME"), List.of("Company"), 100);
        assertEquals(nodeIds(acme, acmeLater), nodeIds(byTicker));
        byTicker.forEach(n -> assertNull(n.getNameEmbedding()));
        assertEquals(sorted(nodeIds(acme, acmeLater, person)), sorted(nodeIds(find(group, map("ticker", "ACME"),
                null, 100))));
        assertEquals(nodeIds(acme, acmeLater), nodeIds(find(group, map("ticker", "ACME"), List.of("Entity",
                "Company"), 100)));

        // Every value must match; numbers compare by value.
        assertEquals(nodeIds(acme, acmeLater), nodeIds(find(group, map("ticker", "ACME", "employees", 50.0), null,
                100)));
        assertEquals(nodeIds(acmeLater), nodeIds(find(group, map("ticker", "ACME", "listed", true), null, 100)));
        assertTrue(find(group, map("ticker", "ACME", "employees", 51L), null, 100).isEmpty());
        assertTrue(find(group, map("ticker", "ACME", "missing", "x"), null, 100).isEmpty());
        assertTrue(find(group, map("ticker", "Acme"), List.of("Company"), 100).isEmpty());
        assertEquals(1, find(group, map("ticker", "ACME"), List.of("Company"), 1).size());
        assertTrue(find(group, map(), null, 100).isEmpty());
    }

    private List<EntityNode> find(String group, Map<String, Object> values, List<String> labels, int limit) {
        return driver().entityNodeOps().getByAttributeValues(group, values, labels, limit);
    }

    @Test
    public void episodeIdsForManyEntitiesComeFromTheirOwnGroupInOneCall() {
        String group = newGroup();
        String otherGroup = newGroup();
        EpisodicNode e1 = episode(group, "one", e -> e.setValidAt(day(2)));
        EpisodicNode e2 = episode(group, "two", e -> e.setValidAt(day(1)));
        EpisodicNode foreign = episode(otherGroup, "foreign", e -> e.setValidAt(day(1)));
        EntityNode alice = entity(group, "Alice");
        EntityNode bob = entity(group, "Bob");
        EntityNode carol = entity(group, "Carol");
        save(e1, e2, foreign);
        save(alice, bob, carol);
        save(mention(group, e1, alice), mention(group, e2, alice), mention(group, e1, bob),
                mention(otherGroup, foreign, bob));
        String unknown = newUuid();

        Map<String, List<String>> found = driver().episodeNodeOps().getEpisodeUuidsByEntityNodeUuids(
                Arrays.asList(alice.getUuid(), bob.getUuid(), carol.getUuid(), unknown, alice.getUuid()));

        assertEquals(4, found.size());
        assertEquals(sorted(List.of(e1.getUuid(), e2.getUuid())), sorted(found.get(alice.getUuid())));
        assertEquals(List.of(e1.getUuid()), found.get(bob.getUuid()));
        assertTrue(found.get(carol.getUuid()).isEmpty());
        assertTrue(found.get(unknown).isEmpty());
        assertTrue(driver().episodeNodeOps().getEpisodeUuidsByEntityNodeUuids(List.of()).isEmpty());
    }
}
