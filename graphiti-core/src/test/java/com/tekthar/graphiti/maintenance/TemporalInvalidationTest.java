// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/TemporalInvalidationTests.cs.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.EdgeTestData.edge;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EntityEdge;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class TemporalInvalidationTest {
    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void olderContradictedFactIsClosedAtTheNewStart() {
        EntityEdge resolved = edge("a", "b", "new").validAt(T0.plusDays(10)).build();
        EntityEdge old = edge("a", "c", "old").validAt(T0).build();

        List<EntityEdge> invalidated = EdgeOperations.applyTemporalInvalidation(resolved,
                new ArrayList<>(Collections.singletonList(old)));

        assertEquals(1, invalidated.size());
        assertSame(old, invalidated.get(0));
        assertEquals(T0.plusDays(10), old.getInvalidAt());
        assertNotNull(old.getExpiredAt());
        assertNull(resolved.getExpiredAt());
    }

    @Test
    void laterCandidateClosesTheNewFactInstead() {
        EntityEdge resolved = edge("a", "b", "new").validAt(T0).build();
        EntityEdge later = edge("a", "c", "later").validAt(T0.plusDays(5)).build();
        EntityEdge latest = edge("a", "d", "latest").validAt(T0.plusDays(9)).build();
        EntityEdge undated = edge("a", "e", "undated").build();
        List<EntityEdge> candidates = new ArrayList<>(Arrays.asList(undated, latest, later));

        List<EntityEdge> invalidated = EdgeOperations.applyTemporalInvalidation(resolved, candidates);

        assertTrue(invalidated.isEmpty());
        assertEquals(T0.plusDays(5), resolved.getInvalidAt());
        assertNotNull(resolved.getExpiredAt());
        // Sorted in place by start date, undated last.
        assertEquals(Arrays.asList(later, latest, undated), candidates);
    }

    @Test
    void factWithEndDateIsExpiredOnArrival() {
        EntityEdge resolved = edge("a", "b", "new").validAt(T0).invalidAt(T0.plusDays(1)).build();

        List<EntityEdge> invalidated = EdgeOperations.applyTemporalInvalidation(resolved, new ArrayList<>());

        assertTrue(invalidated.isEmpty());
        assertNotNull(resolved.getExpiredAt());
    }

    @Test
    void nonOverlappingFactsDoNotConflict() {
        EntityEdge resolved = edge("a", "b", "new").validAt(T0.plusDays(10)).invalidAt(T0.plusDays(20)).build();
        EntityEdge endedBefore = edge("a", "c", "ended").validAt(T0).invalidAt(T0.plusDays(10)).build();
        EntityEdge startsAfter = edge("a", "d", "after").validAt(T0.plusDays(20)).build();
        EntityEdge undated = edge("a", "e", "undated").build();

        List<EntityEdge> invalidated = EdgeOperations.resolveEdgeContradictions(resolved,
                Arrays.asList(endedBefore, startsAfter, undated));

        assertTrue(invalidated.isEmpty());
        assertEquals(T0.plusDays(10), endedBefore.getInvalidAt());
        assertNull(startsAfter.getInvalidAt());
        assertNull(undated.getExpiredAt());
    }

    @Test
    void existingExpiryIsKept() {
        OffsetDateTime expired = T0.minusDays(100);
        EntityEdge resolved = edge("a", "b", "new").validAt(T0.plusDays(10)).build();
        EntityEdge old = edge("a", "c", "old").validAt(T0).build();
        old.setExpiredAt(expired);

        EdgeOperations.resolveEdgeContradictions(resolved, Collections.singletonList(old));

        assertEquals(expired, old.getExpiredAt());
        assertEquals(T0.plusDays(10), old.getInvalidAt());
    }

    @Test
    void comparesInstantsAcrossOffsets() {
        EntityEdge resolved = edge("a", "b", "new")
                .validAt(OffsetDateTime.of(2026, 1, 1, 10, 0, 0, 0, ZoneOffset.ofHours(5))).build();
        // 06:00 UTC is after 05:00 UTC, even though 06:00+00:00 reads earlier than 10:00+05:00.
        EntityEdge later = edge("a", "c", "later")
                .validAt(OffsetDateTime.of(2026, 1, 1, 6, 0, 0, 0, ZoneOffset.UTC)).build();

        List<EntityEdge> invalidated = EdgeOperations.applyTemporalInvalidation(resolved,
                new ArrayList<>(Collections.singletonList(later)));

        assertTrue(invalidated.isEmpty());
        assertEquals(later.getValidAt(), resolved.getInvalidAt());
    }
}
