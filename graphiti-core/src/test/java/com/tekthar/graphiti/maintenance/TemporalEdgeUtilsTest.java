// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_temporal_edge_utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EntityEdge;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class TemporalEdgeUtilsTest {
    private static OffsetDateTime dt(int year, int month, int day) {
        return OffsetDateTime.of(year, month, day, 0, 0, 0, 0, ZoneOffset.UTC);
    }

    static Stream<Arguments> futureAssertions() {
        return Stream.of(
                Arguments.of("Emma will relocate to Tokyo on December 25, 2022", dt(2022, 12, 25), null),
                Arguments.of("David will launch the TechNova mobile app on September 1, 2026", dt(2026, 9, 1), null),
                Arguments.of("The team will ship version 2.0 by the end of Q3 2025", dt(2025, 9, 30), null),
                Arguments.of("Maria will pay back the loan by March 2026", null, null));
    }

    @ParameterizedTest
    @MethodSource("futureAssertions")
    void futureAssertionsAreValidAtReferenceTime(String fact, OffsetDateTime validAt, OffsetDateTime invalidAt) {
        OffsetDateTime referenceTime = dt(2020, 1, 1);

        TemporalEdgeUtils.TemporalBounds bounds =
                TemporalEdgeUtils.normalizeFutureTemporalBounds(fact, referenceTime, validAt, invalidAt);

        assertEquals(referenceTime, bounds.getValidAt());
        assertEquals(invalidAt, bounds.getInvalidAt());
    }

    @Test
    void futureSoftDeadlineIsNotInvalidAt() {
        OffsetDateTime referenceTime = dt(2020, 1, 1);

        TemporalEdgeUtils.TemporalBounds bounds = TemporalEdgeUtils.normalizeFutureTemporalBounds(
                "Alice will complete the project by July 30, 2024", referenceTime, dt(2024, 7, 30), dt(2024, 7, 30));

        assertEquals(referenceTime, bounds.getValidAt());
        assertNull(bounds.getInvalidAt());
    }

    @Test
    void futureOngoingStateEndKeepsInvalidAt() {
        OffsetDateTime referenceTime = dt(2020, 1, 1);
        OffsetDateTime end = dt(2024, 12, 25);

        TemporalEdgeUtils.TemporalBounds bounds = TemporalEdgeUtils.normalizeFutureTemporalBounds(
                "TinyBirds styles will be unavailable until December 25, 2024", referenceTime, null, end);

        assertEquals(referenceTime, bounds.getValidAt());
        assertEquals(end, bounds.getInvalidAt());
    }

    @Test
    void completedEventDateIsUnchanged() {
        OffsetDateTime start = dt(2024, 9, 1);

        TemporalEdgeUtils.TemporalBounds bounds = TemporalEdgeUtils.normalizeFutureTemporalBounds(
                "David launched the TechNova mobile app on September 1, 2024", dt(2020, 1, 1), start, null);

        assertEquals(start, bounds.getValidAt());
        assertNull(bounds.getInvalidAt());
    }

    @ParameterizedTest
    @ValueSource(strings = {"She'll call tomorrow", "Bob PLANS TO move", "The release is scheduled to ship"})
    void contractionsAndPlansCountAsFuture(String fact) {
        OffsetDateTime referenceTime = dt(2020, 1, 1);
        TemporalEdgeUtils.TemporalBounds bounds =
                TemporalEdgeUtils.normalizeFutureTemporalBounds(fact, referenceTime, dt(2021, 1, 1), null);
        assertEquals(referenceTime, bounds.getValidAt());
    }

    @Test
    void resultsAreUtc() {
        OffsetDateTime local = OffsetDateTime.of(2024, 1, 1, 12, 0, 0, 0, ZoneOffset.ofHours(5));
        TemporalEdgeUtils.TemporalBounds bounds =
                TemporalEdgeUtils.normalizeFutureTemporalBounds("Alice knows Bob", null, local, null);
        assertEquals(ZoneOffset.UTC, bounds.getValidAt().getOffset());
        assertTrue(local.isEqual(bounds.getValidAt()));
    }

    @Test
    void applyExtractedTimestampsParsesAndNormalizes() {
        EntityEdge edge = new EntityEdge("g", "a", "b", OffsetDateTime.now(ZoneOffset.UTC), "WILL_MOVE",
                "Emma will relocate to Tokyo on December 25, 2022");

        TemporalEdgeUtils.applyExtractedTimestamps(edge, "2022-12-25T00:00:00Z", "garbage", dt(2020, 1, 1));

        assertEquals(dt(2020, 1, 1), edge.getValidAt());
        assertNull(edge.getInvalidAt());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "2025-04-30T00:00:00Z|2025-04-30T00:00:00Z",
        "2025-04-30T10:15:30.123456Z|2025-04-30T10:15:30.123456Z",
        "2025-04-30T10:15:30+02:00|2025-04-30T08:15:30Z",
        "2025-04-30T10:15:30+0200|2025-04-30T08:15:30Z",
        "2025-04-30T10:15|2025-04-30T10:15:00Z",
        "2025-04-30 10:15:30|2025-04-30T10:15:30Z",
        "2025-04-30|2025-04-30T00:00:00Z",
        // Python keeps microseconds and drops further digits.
        "2025-04-30T10:15:30.123456789Z|2025-04-30T10:15:30.123456Z",
        "2025-W18-3T10|2025-04-30T10:00:00Z",
        "20250430X101530,5-0130|2025-04-30T11:45:30.5Z",
    })
    void tryParseIsoDateTimeAcceptsIsoForms(String text, String expected) {
        OffsetDateTime value = TemporalEdgeUtils.tryParseIsoDateTime(text);
        assertNotNull(value);
        assertEquals(OffsetDateTime.parse(expected), value);
        assertEquals(ZoneOffset.UTC, value.getOffset());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "April 30, 2025", "2025-13-01", "2025-04-30T25:00:00Z", "2025-04-30T24:00:00",
        "2025-04-30T",
        // Python raises OverflowError here; the port treats it as unparseable (a documented deviation).
        "0001-01-01T00:00:00+01:00"})
    void tryParseIsoDateTimeRejectsOtherText(String text) {
        assertNull(TemporalEdgeUtils.tryParseIsoDateTime(text));
    }
}
