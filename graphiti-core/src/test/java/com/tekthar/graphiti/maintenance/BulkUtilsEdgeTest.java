// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/BulkUtilsEdgeTests.cs.

package com.tekthar.graphiti.maintenance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EpisodicEdge;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.AbstractMap;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BulkUtilsEdgeTest {
    private static EntityEdge edge(String name, String fact, String source, String target) {
        return new EntityEdge("group", source, target, OffsetDateTime.now(ZoneOffset.UTC), name, fact);
    }

    private static Map.Entry<String, String> p(String a, String b) {
        return new AbstractMap.SimpleImmutableEntry<>(a, b);
    }

    @Test
    void buildDirectedUuidMapEmpty() {
        assertTrue(BulkUtils.buildDirectedUuidMap(Collections.emptyList()).isEmpty());
    }

    @Test
    void buildDirectedUuidMapChain() {
        Map<String, String> mapping = BulkUtils.buildDirectedUuidMap(Arrays.asList(p("a", "b"), p("b", "c")));

        assertEquals("c", mapping.get("a"));
        assertEquals("c", mapping.get("b"));
        assertEquals("c", mapping.get("c"));
    }

    @Test
    void buildDirectedUuidMapPreservesDirection() {
        Map<String, String> mapping = BulkUtils.buildDirectedUuidMap(
                Arrays.asList(p("zzz-alias", "aaa-canonical"), p("alias", "canonical")));

        assertEquals("canonical", mapping.get("alias"));
        assertEquals("canonical", mapping.get("canonical"));
        assertEquals("aaa-canonical", mapping.get("zzz-alias"));
    }

    @Test
    void compressUuidMapMapsToSmallestIdInEachGroup() {
        Map<String, String> mapping = BulkUtils.compressUuidMap(Arrays.asList(p("c", "b"), p("b", "d"), p("x", "y")));

        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("b", "b");
        expected.put("c", "b");
        expected.put("d", "b");
        expected.put("x", "x");
        expected.put("y", "x");
        assertEquals(expected, mapping);
    }

    @Test
    void resolveEdgePointersUpdatesSources() {
        EntityEdge edge = edge("knows", "fact", "alias", "target");

        List<EntityEdge> surviving = BulkUtils.resolveEdgePointers(Collections.singletonList(edge),
                Collections.singletonMap("alias", "canonical"));

        assertEquals("canonical", edge.getSourceNodeUuid());
        assertEquals("target", edge.getTargetNodeUuid());
        assertEquals(Collections.singletonList(edge), surviving);
    }

    @Test
    void resolveEdgePointersDropsEdgesCollapsedOntoOneNode() {
        EntityEdge collapsing = edge("pinned_at", "Postgres is pinned at Postgres 16.", "postgres", "postgres-16");
        EntityEdge survivingEdge = edge("knows", "fact", "alias", "target");
        Map<String, String> map = new LinkedHashMap<>();
        map.put("postgres-16", "postgres");
        map.put("alias", "canonical");

        List<EntityEdge> surviving = BulkUtils.resolveEdgePointers(Arrays.asList(collapsing, survivingEdge), map);

        assertEquals(Collections.singletonList(survivingEdge), surviving);
    }

    @Test
    void resolveEdgePointersKeepsOriginalSelfEdges() {
        EntityEdge selfEdge = edge("feels_happy", "Alice feels happy", "alice", "alice");
        EntityEdge remappedSelfEdge = edge("jogs", "Alice goes jogging every morning", "alice-alias", "alice-alias");

        List<EntityEdge> surviving = BulkUtils.resolveEdgePointers(Arrays.asList(selfEdge, remappedSelfEdge),
                Collections.singletonMap("alice-alias", "alice"));

        assertEquals(Arrays.asList(selfEdge, remappedSelfEdge), surviving);
        assertEquals("alice", remappedSelfEdge.getSourceNodeUuid());
        assertEquals("alice", remappedSelfEdge.getTargetNodeUuid());
    }

    @Test
    void resolveEdgePointersWorksOnEpisodicEdges() {
        EpisodicEdge edge = new EpisodicEdge("g", "episode", "alias", OffsetDateTime.now(ZoneOffset.UTC));

        List<EpisodicEdge> surviving = BulkUtils.resolveEdgePointers(Collections.singletonList(edge),
                Collections.singletonMap("alias", "canonical"));

        assertEquals(1, surviving.size());
        assertEquals("canonical", surviving.get(0).getTargetNodeUuid());
    }
}
