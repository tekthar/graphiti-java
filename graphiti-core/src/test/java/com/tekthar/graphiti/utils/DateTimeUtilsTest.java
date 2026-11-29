// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Utils/DateTimeUtilsTests.cs.

package com.tekthar.graphiti.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class DateTimeUtilsTest {
    @Test
    void utcNowIsUtcAndUsesTheClock() {
        OffsetDateTime fixedTime = OffsetDateTime.of(2026, 11, 12, 9, 30, 0, 0, ZoneOffset.UTC);
        Clock clock = Clock.fixed(fixedTime.toInstant(), ZoneOffset.ofHours(5));

        assertEquals(fixedTime, DateTimeUtils.utcNow(clock));
        assertEquals(ZoneOffset.UTC, DateTimeUtils.utcNow().getOffset());
    }

    @Test
    void ensureUtcConvertsOffsetsToUtc() {
        OffsetDateTime local = OffsetDateTime.of(2026, 11, 12, 10, 0, 0, 0, ZoneOffset.ofHours(2));

        OffsetDateTime utc = DateTimeUtils.ensureUtc(local);

        assertEquals(ZoneOffset.UTC, utc.getOffset());
        assertEquals(8, utc.getHour());
        assertTrue(local.isEqual(utc));
    }

    @Test
    void ensureUtcPassesNullThrough() {
        assertNull(DateTimeUtils.ensureUtc((OffsetDateTime) null));
        assertNull(DateTimeUtils.ensureUtc((LocalDateTime) null));
        assertNull(DateTimeUtils.ensureUtc((Instant) null));
    }

    @Test
    void ensureUtcTreatsADatetimeWithNoZoneAsUtc() {
        LocalDateTime naive = LocalDateTime.of(2026, 11, 12, 10, 0);

        OffsetDateTime utc = DateTimeUtils.ensureUtc(naive);

        assertEquals(ZoneOffset.UTC, utc.getOffset());
        assertEquals(10, utc.getHour());
    }

    @Test
    void ensureUtcConvertsInstants() {
        Instant instant = Instant.parse("2026-11-12T10:00:00Z");

        assertEquals(OffsetDateTime.of(2026, 11, 12, 10, 0, 0, 0, ZoneOffset.UTC), DateTimeUtils.ensureUtc(instant));
    }
}
