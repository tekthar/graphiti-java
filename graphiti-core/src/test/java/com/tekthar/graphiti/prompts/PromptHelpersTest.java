// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Prompts/PromptHelpersTests.cs.

package com.tekthar.graphiti.prompts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigInteger;
import java.time.DayOfWeek;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * {@link PromptHelpers#toPromptJson} must produce exactly what Python's {@code json.dumps} produces. Every expected
 * string here was printed by Python 3 with the same arguments.
 */
class PromptHelpersTest {
    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static Map<String, Object> sample() {
        return map("a", 1, "b", Arrays.asList(1, 2, map("c", null)), "d", true, "e", "x");
    }

    @Test
    void minifiedOutputUsesPythonSeparatorsAndKeepsKeyOrder() {
        assertEquals("{\"a\": 1, \"b\": [1, 2, {\"c\": null}], \"d\": true, \"e\": \"x\"}",
                PromptHelpers.toPromptJson(sample()));
    }

    @Test
    void indentedOutputMatchesJsonDumpsIndent() {
        Map<String, Object> data = map("a", 1, "b", new Object[] {1, 2, map("c", null)}, "e", new Object[0], "f",
                new HashMap<String, Object>());

        assertEquals("{\n  \"a\": 1,\n  \"b\": [\n    1,\n    2,\n    {\n      \"c\": null\n    }\n  ],\n  \"e\": [],\n"
                + "  \"f\": {}\n}", PromptHelpers.toPromptJson(data, false, 2));
        assertEquals("[]", PromptHelpers.toPromptJson(new int[0], false, 2));
        assertEquals("{}", PromptHelpers.toPromptJson(new HashMap<String, Integer>(), false, 4));
        assertEquals("[\n[]\n]", PromptHelpers.toPromptJson(new int[][] {new int[0]}, false, 0));
    }

    @Test
    void nonAsciiIsKeptByDefaultAndEscapedWithEnsureAscii() {
        String text = "Zürich 😀 \u2028 \u007f";

        assertEquals("\"Zürich 😀 \u2028 \u007f\"", PromptHelpers.toPromptJson(text));
        assertEquals("\"Z\\u00fcrich \\ud83d\\ude00 \\u2028 \\u007f\"", PromptHelpers.toPromptJson(text, true, null));
    }

    @Test
    void controlCharactersQuotesAndBackslashesAreEscaped() {
        assertEquals("\"q\\\"b\\\\s\\n\\r\\t\\b\\f\\u0000\\u001f\"",
                PromptHelpers.toPromptJson("q\"b\\s\n\r\t\b\f\u0000\u001f"));
    }

    @Test
    void floatsRenderLikePythonRepr() {
        Object[] values = {
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1e22, 5e-324, 1.7976931348623157e308,
            0.1 + 0.2, 100.0, 1e16, 123456789012345678.0, 1e-5, 0.0001, -0.0, 12345.678,
        };

        assertEquals("[NaN, Infinity, -Infinity, 1e+22, 5e-324, 1.7976931348623157e+308, 0.30000000000000004, 100.0, "
                + "1e+16, 1.2345678901234568e+17, 1e-05, 0.0001, -0.0, 12345.678]", PromptHelpers.toPromptJson(values));
    }

    @Test
    void integersOfAnySizeRenderAsDigits() {
        assertEquals("18446744073709551616", PromptHelpers.toPromptJson(BigInteger.TWO.pow(64)));
        assertEquals("[18446744073709551615, -5, 7]", PromptHelpers.toPromptJson(
                new Object[] {new BigInteger("18446744073709551615"), (byte) -5, (short) 7}));
    }

    @Test
    void nonStringKeysConvertLikePython() {
        Map<Object, String> ints = new LinkedHashMap<>();
        ints.put(1, "a");
        assertEquals("{\"1\": \"a\"}", PromptHelpers.toPromptJson(ints));
        Map<Object, String> bools = new LinkedHashMap<>();
        bools.put(true, "b");
        assertEquals("{\"true\": \"b\"}", PromptHelpers.toPromptJson(bools));
        Map<Object, String> doubles = new LinkedHashMap<>();
        doubles.put(2.5, "d");
        assertEquals("{\"2.5\": \"d\"}", PromptHelpers.toPromptJson(doubles));
    }

    @Test
    void datetimesRenderAsTheirIsoformatString() {
        // Upstream passes dt.isoformat() strings (json.dumps rejects datetimes); an OffsetDateTime renders the same.
        OffsetDateTime timestamp = OffsetDateTime.of(2025, 1, 3, 9, 30, 15, 123_456_700, ZoneOffset.UTC);

        assertEquals("\"2025-01-03T09:30:15.123456+00:00\"", PromptHelpers.toPromptJson(timestamp));
        List<Object> episodes = new ArrayList<>();
        episodes.add(map("content", "hi", "timestamp",
                OffsetDateTime.of(2025, 1, 3, 9, 30, 0, 0, ZoneOffset.ofHoursMinutes(-5, -30))));
        episodes.add(map("content", "yo", "timestamp", null));
        assertEquals("[{\"content\": \"hi\", \"timestamp\": \"2025-01-03T09:30:00-05:30\"}, "
                + "{\"content\": \"yo\", \"timestamp\": null}]", PromptHelpers.toPromptJson(episodes));
    }

    @Test
    void jsonNodesRenderLikeJsonLoadsValues() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        assertEquals("{\"i\": 10, \"f\": 1.0, \"e\": 100.0, \"s\": \"é\", \"n\": null, \"l\": [true, false]}",
                PromptHelpers.toPromptJson(mapper.readTree(
                        "{\"i\": 10, \"f\": 1.0, \"e\": 1e2, \"s\": \"é\", \"n\": null, \"l\": [true, false]}")));
        ObjectNode node = mapper.createObjectNode();
        node.putArray("x").add(1).add("two").add(3.5);
        node.putObject("y").putNull("z");
        assertEquals("{\"x\": [1, \"two\", 3.5], \"y\": {\"z\": null}}", PromptHelpers.toPromptJson(node));
    }

    @Test
    void sortedMapsAndImmutableListsAreSupported() {
        Map<String, List<String>> data = new TreeMap<>();
        data.put("b", List.of("1"));
        data.put("a", List.of());

        assertEquals("{\"a\": [], \"b\": [\"1\"]}", PromptHelpers.toPromptJson(data));
    }

    @Test
    void unsupportedValuesThrow() {
        UnsupportedOperationException ex = assertThrows(UnsupportedOperationException.class,
                () -> PromptHelpers.toPromptJson(new Object()));
        assertTrue(ex.getMessage().contains("is not JSON serializable"));
        assertThrows(UnsupportedOperationException.class, () -> PromptHelpers.toPromptJson(DayOfWeek.MONDAY));
    }

    @Test
    void doNotEscapeUnicodeNoteMatchesUpstream() {
        assertEquals("\nDo not escape unicode characters.\n", PromptHelpers.DO_NOT_ESCAPE_UNICODE);
    }
}
