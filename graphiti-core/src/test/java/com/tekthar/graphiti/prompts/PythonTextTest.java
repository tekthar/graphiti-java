// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Prompts/PythonTextTests.cs.

package com.tekthar.graphiti.prompts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Python's {@code str()} and {@code repr()}; every expected string was printed by Python 3. */
class PythonTextTest {
    @Test
    void strOfAStringIsTheStringAndContainersUseRepr() {
        assertEquals("it's", PythonText.str("it's"));
        assertEquals("None", PythonText.str(null));
        assertEquals("True", PythonText.str(true));
        Map<String, Object> entityType = new LinkedHashMap<>();
        entityType.put("entity_type_id", 0);
        entityType.put("entity_type_name", "Entity");
        entityType.put("entity_type_description", null);
        assertEquals("[{'entity_type_id': 0, 'entity_type_name': 'Entity', 'entity_type_description': None}]",
                PythonText.str(List.of(entityType)));
    }

    static Stream<Arguments> stringReprs() {
        return Stream.of(
                Arguments.of("it's", "\"it's\""),
                Arguments.of("say \"hi\"", "'say \"hi\"'"),
                Arguments.of("both ' and \"", "'both \\' and \"'"),
                Arguments.of("é", "'é'"),
                Arguments.of("😀", "'😀'"),
                Arguments.of("\ue000", "'\\ue000'"),
                Arguments.of(new String(Character.toChars(0xe0001)), "'\\U000e0001'"),
                Arguments.of("a\u00a0b\u200bc\u2028", "'a\\xa0b\\u200bc\\u2028'"),
                Arguments.of("x\u0001y\u007fz\u0085", "'x\\x01y\\x7fz\\x85'"),
                Arguments.of("tab\there\nnew\rret\\", "'tab\\there\\nnew\\rret\\\\'"));
    }

    @ParameterizedTest
    @MethodSource("stringReprs")
    void reprOfStringsMatchesCpython(String value, String expected) {
        assertEquals(expected, PythonText.repr(value));
    }

    static Stream<Arguments> floatReprs() {
        return Stream.of(
                Arguments.of(0.1 + 0.2, "0.30000000000000004"),
                Arguments.of(1e22, "1e+22"),
                Arguments.of(5e-324, "5e-324"),
                Arguments.of(1e16, "1e+16"),
                Arguments.of(9999999999999998.0, "9999999999999998.0"),
                Arguments.of(1.5e-7, "1.5e-07"),
                Arguments.of(123e-20, "1.23e-18"),
                Arguments.of(3.0, "3.0"),
                Arguments.of(-0.0, "-0.0"),
                Arguments.of(0.0001, "0.0001"),
                Arguments.of(Double.NaN, "nan"),
                Arguments.of(Double.NEGATIVE_INFINITY, "-inf"));
    }

    @ParameterizedTest
    @MethodSource("floatReprs")
    void floatReprMatchesCpython(double value, String expected) {
        assertEquals(expected, PythonText.floatRepr(value));
    }

    @Test
    void datetimesRenderLikePythonDatetimes() {
        OffsetDateTime utc = OffsetDateTime.of(2025, 1, 3, 9, 30, 15, 123_456_700, ZoneOffset.UTC);
        OffsetDateTime offset = OffsetDateTime.of(2025, 1, 3, 9, 30, 0, 0, ZoneOffset.ofHoursMinutes(-5, -30));

        assertEquals("2025-01-03 09:30:15.123456+00:00", PythonText.str(utc));
        assertEquals("2025-01-03T09:30:15.123456+00:00", PythonText.isoFormat(utc));
        assertEquals("2025-01-03T09:30:00-05:30", PythonText.isoFormat(offset));
        assertEquals("2025-01-03T00:00:00", PythonText.isoFormat(LocalDateTime.of(2025, 1, 3, 0, 0)));
        assertEquals("2025-01-03T00:00:00+00:00",
                PythonText.isoFormat(OffsetDateTime.of(2025, 1, 3, 0, 0, 0, 0, ZoneOffset.UTC)));
        assertEquals("datetime.datetime(2025, 1, 3, 0, 0)", PythonText.repr(LocalDateTime.of(2025, 1, 3, 0, 0)));
        assertEquals("datetime.datetime(2025, 1, 3, 9, 30, tzinfo=datetime.timezone(datetime.timedelta(days=-1, "
                + "seconds=66600)))", PythonText.repr(offset));
    }

    @Test
    void truthinessMatchesPython() {
        assertFalse(PythonText.isTruthy(null));
        assertFalse(PythonText.isTruthy(""));
        assertFalse(PythonText.isTruthy(0));
        assertFalse(PythonText.isTruthy(0.0));
        assertFalse(PythonText.isTruthy(new String[0]));
        assertFalse(PythonText.isTruthy(new HashMap<String, Object>()));
        assertTrue(PythonText.isTruthy("x"));
        assertTrue(PythonText.isTruthy(List.of(0)));
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("a", null);
        assertTrue(PythonText.isTruthy(withNull));
    }

    @Test
    void lenCountsListsMapsAndStrings() {
        assertEquals(3, PythonText.len(Arrays.asList(1, 2, 3)));
        assertEquals(1, PythonText.len(Map.of("a", 1)));
        assertEquals(2, PythonText.len("ab"));
        assertThrows(UnsupportedOperationException.class, () -> PythonText.len(null));
    }
}
