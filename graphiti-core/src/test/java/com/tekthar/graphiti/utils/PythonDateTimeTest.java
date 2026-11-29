// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: graphiti-net exercises PythonDateTime through its maintenance tests; these check the
// parser directly against what CPython 3.13's datetime.fromisoformat accepts.

package com.tekthar.graphiti.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PythonDateTimeTest {
    @ParameterizedTest
    @CsvSource({
        "2025-04-30T00:00:00Z, 2025-04-30T00:00Z",
        "2025-04-30T10:15:30.123456Z, 2025-04-30T10:15:30.123456Z",
        "2025-04-30T10:15:30+02:00, 2025-04-30T08:15:30Z",
        "2025-04-30 10:15, 2025-04-30T10:15Z",
        "2025-04-30, 2025-04-30T00:00Z",
        "20250430T101530, 2025-04-30T10:15:30Z",
        "2025-W18-3, 2025-04-30T00:00Z",
        "2025-04-30T10:15:30.5-05:30, 2025-04-30T15:45:30.500Z",
        "'2025-04-30T10:15:30,25Z', 2025-04-30T10:15:30.250Z",
    })
    void acceptsWhatPythonAccepts(String text, String expectedUtc) {
        PythonDateTime.Parsed parsed = PythonDateTime.tryFromIsoFormat(text);
        assertNotNull(parsed, text);
        assertEquals(OffsetDateTime.parse(expectedUtc), parsed.toUtc());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2025", "2025-13-01", "2025-02-30", "2025-04-30T25:00:00", "not a date",
        "2025-04-30T10:15:30+25:00", "2025-04-30T10:15:30Zjunk", "2025-04-30T10:15:30."})
    void rejectsWhatPythonRejects(String text) {
        assertNull(PythonDateTime.tryFromIsoFormat(text), text);
    }

    @Test
    void naiveDatetimesHaveNoOffset() {
        PythonDateTime.Parsed parsed = PythonDateTime.tryFromIsoFormat("2025-04-30T10:15:30");
        assertNotNull(parsed);
        assertNull(parsed.getOffset());
        assertEquals(LocalDateTime.of(2025, 4, 30, 10, 15, 30), parsed.getLocal());
        assertEquals(OffsetDateTime.of(2025, 4, 30, 10, 15, 30, 0, ZoneOffset.UTC), parsed.toUtc());
    }

    @Test
    void offsetsKeepSeconds() {
        PythonDateTime.Parsed parsed = PythonDateTime.tryFromIsoFormat("2025-04-30T10:15:30+01:02:03");
        assertNotNull(parsed);
        assertEquals(Duration.ofSeconds(3723), parsed.getOffset());
    }

    @Test
    void instantsOutsideTheRangeHaveNoUtcValue() {
        PythonDateTime.Parsed parsed = PythonDateTime.tryFromIsoFormat("0001-01-01T00:00:00+01:00");
        assertNotNull(parsed);
        assertNull(parsed.toUtc());
    }
}
