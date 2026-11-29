// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Differential/Fixture.cs.

package com.tekthar.graphiti.maintenance;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.prompts.PythonText;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Loads the differential fixtures that graphiti-net's parity/python/generate_differential_fixtures.py writes from
 * upstream's own functions (copied into {@code src/test/resources/differential}), and decodes their values.
 */
final class DifferentialFixture {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
    private static final Map<String, JsonNode> DOCUMENTS = new ConcurrentHashMap<>();

    private DifferentialFixture() {
    }

    /** One recorded call. */
    static final class Case {
        final int index;
        final JsonNode input;
        final JsonNode output;
        final JsonNode raw;

        Case(int index, JsonNode input, JsonNode output, JsonNode raw) {
            this.index = index;
            this.input = input;
            this.output = output;
            this.raw = raw;
        }

        /** A boolean flag recorded next to input and output, false when absent. */
        boolean flag(String name) {
            JsonNode value = raw.get(name);
            return value != null && value.isBoolean() && value.booleanValue();
        }
    }

    /** The cases recorded for one upstream function. */
    static List<Case> cases(String file, String function) {
        JsonNode document = DOCUMENTS.computeIfAbsent(file, f -> {
            try (InputStream in = DifferentialFixture.class.getResourceAsStream("/differential/" + f + ".json")) {
                if (in == null) {
                    throw new IllegalStateException("Missing fixture " + f);
                }
                return MAPPER.readTree(in);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        List<Case> cases = new ArrayList<>();
        int i = 0;
        for (JsonNode c : document.get(function)) {
            cases.add(new Case(i++, c.get("input"), c.get("output"), c));
        }
        assertFalse(cases.isEmpty());
        return cases;
    }

    /**
     * A JSON value as the Java value the port takes for the Python value: dicts become insertion-ordered maps, lists
     * lists, tuples lists, ints {@link Long} or {@link BigInteger}, floats {@link Double}, datetimes
     * {@link OffsetDateTime} (naive ones in UTC), and dicts with non-string keys a list of entries.
     */
    static Object decode(JsonNode element) {
        if (element == null || element.isNull()) {
            return null;
        }
        if (element.isBoolean()) {
            return element.booleanValue();
        }
        if (element.isTextual()) {
            return element.textValue();
        }
        if (element.isNumber()) {
            if (element.isIntegralNumber()) {
                BigInteger value = element.bigIntegerValue();
                return value.bitLength() < 64 ? (Object) value.longValue() : value;
            }
            return element.doubleValue();
        }
        if (element.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonNode item : element) {
                list.add(decode(item));
            }
            return list;
        }
        Map.Entry<String, JsonNode> tagged = tagged(element);
        if (tagged != null) {
            JsonNode body = tagged.getValue();
            switch (tagged.getKey()) {
                case "$dt":
                    return dt(body);
                case "$float":
                    return floatValue(body);
                case "$tuple":
                case "$set":
                    return decode(body);
                case "$pairs":
                    List<Map.Entry<Object, Object>> pairs = new ArrayList<>();
                    for (JsonNode p : body) {
                        pairs.add(new AbstractMap.SimpleEntry<>(decode(p.get(0)), decode(p.get(1))));
                    }
                    return pairs;
                default:
                    throw new UnsupportedOperationException(tagged.getKey());
            }
        }
        Map<String, Object> map = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = element.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            map.put(field.getKey(), decode(field.getValue()));
        }
        return map;
    }

    /** A {@code {"$dt": ...}} value, or {@code null}. */
    static OffsetDateTime dateTime(JsonNode element) {
        return element == null || element.isNull() ? null : dt(element.get("$dt"));
    }

    static List<String> strings(JsonNode element) {
        List<String> list = new ArrayList<>();
        for (JsonNode e : element) {
            list.add(e.textValue());
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(JsonNode element) {
        return (Map<String, Object>) decode(element);
    }

    static String raises(JsonNode output) {
        if (output != null && output.isObject() && output.has("$raises")) {
            return output.get("$raises").asText();
        }
        return null;
    }

    static Map.Entry<String, JsonNode> tagged(JsonNode element) {
        if (element == null || !element.isObject() || element.size() != 1) {
            return null;
        }
        Map.Entry<String, JsonNode> only = element.fields().next();
        return only.getKey().startsWith("$") ? only : null;
    }

    private static OffsetDateTime dt(JsonNode body) {
        String text = body.textValue();
        try {
            return OffsetDateTime.parse(text);
        } catch (java.time.format.DateTimeParseException e) {
            return LocalDateTime.parse(text).atOffset(ZoneOffset.UTC);
        }
    }

    private static double floatValue(JsonNode body) {
        switch (body.textValue()) {
            case "nan":
                return Double.NaN;
            case "inf":
                return Double.POSITIVE_INFINITY;
            case "-inf":
                return Double.NEGATIVE_INFINITY;
            default:
                throw new UnsupportedOperationException(body.textValue());
        }
    }

    /** Collects every mismatch of a run so one failing test lists all differing cases, not just the first. */
    static final class Mismatches {
        private final String function;
        private final List<String> messages = new ArrayList<>();
        private int checked;

        Mismatches(String function) {
            this.function = function;
        }

        void add(Case c, String message) {
            messages.add("case " + c.index + ": " + message + "\n    input: " + shorten(c.input.toString()));
        }

        /** Compares an actual value with upstream's recorded value; see {@link #same}. */
        void equal(Case c, JsonNode expected, Object actual) {
            equal(c, expected, actual, "output", 0);
        }

        void equal(Case c, JsonNode expected, Object actual, String what) {
            equal(c, expected, actual, what, 0);
        }

        void equal(Case c, JsonNode expected, Object actual, String what, double relTol) {
            checked++;
            String[] why = new String[1];
            if (!same(expected, actual, relTol, why)) {
                add(c, what + " differs (" + why[0] + ")\n    upstream: " + shorten(expected.toString())
                        + "\n    port:     " + shorten(show(actual)));
            }
        }

        void check(Case c, boolean ok, Supplier<String> message) {
            checked++;
            if (!ok) {
                add(c, message.get());
            }
        }

        /** Fails with every mismatch collected. */
        void assertNone() {
            assertTrue(checked > 0, function + ": nothing was compared");
            if (!messages.isEmpty()) {
                fail(function + ": " + messages.size() + " of " + checked + " comparisons differ from upstream:\n"
                        + String.join("\n", messages.subList(0, Math.min(25, messages.size()))));
            }
        }
    }

    /**
     * Whether a Java value equals a recorded Python value: ints exactly, floats exactly or within {@code relTol}
     * (relative, with the same bound as an absolute floor), strings exactly, datetimes by instant and UTC offset (a
     * naive Python datetime is UTC), dicts with keys in order, sets in any order. {@code {"$now": true}} matches any
     * datetime within the last hour.
     */
    static boolean same(JsonNode expected, Object actual, double relTol, String[] why) {
        why[0] = "";
        actual = PythonText.normalize(actual);
        Map.Entry<String, JsonNode> tagged = tagged(expected);
        if (tagged != null) {
            JsonNode body = tagged.getValue();
            switch (tagged.getKey()) {
                case "$now":
                    if (actual instanceof OffsetDateTime && Duration.between((OffsetDateTime) actual,
                            OffsetDateTime.now(ZoneOffset.UTC)).abs().compareTo(Duration.ofHours(1)) < 0) {
                        return true;
                    }
                    why[0] = "expected the current time";
                    return false;
                case "$dt":
                    OffsetDateTime dt = (OffsetDateTime) decode(expected);
                    if (actual instanceof OffsetDateTime && ((OffsetDateTime) actual).isEqual(dt)
                            && ((OffsetDateTime) actual).getOffset().equals(dt.getOffset())) {
                        return true;
                    }
                    why[0] = "datetime";
                    return false;
                case "$float":
                    return sameFloat((Double) decode(expected), actual, relTol, why);
                case "$tuple":
                    return sameSequence(body, actual, relTol, why);
                case "$set":
                    List<Object> items = actual instanceof String ? null : PythonText.sequenceItems(actual);
                    if (items == null) {
                        why[0] = "expected a set";
                        return false;
                    }
                    List<String> expectedItems = new ArrayList<>();
                    for (JsonNode e : body) {
                        expectedItems.add(show(decode(e)));
                    }
                    List<String> actualItems = new ArrayList<>();
                    for (Object o : items) {
                        actualItems.add(show(o));
                    }
                    Collections.sort(expectedItems);
                    Collections.sort(actualItems);
                    if (expectedItems.equals(actualItems)) {
                        return true;
                    }
                    why[0] = "set";
                    return false;
                case "$pairs":
                    List<Map.Entry<JsonNode, JsonNode>> pairs = new ArrayList<>();
                    for (JsonNode p : body) {
                        pairs.add(new AbstractMap.SimpleEntry<>(p.get(0), p.get(1)));
                    }
                    return sameMapping(pairs, actual, relTol, why);
                case "$raises":
                    why[0] = "upstream raised " + body.asText();
                    return false;
                default:
                    break;
            }
        }

        if (expected.isNull()) {
            why[0] = "expected None";
            return actual == null;
        }
        if (expected.isBoolean()) {
            why[0] = "bool";
            return actual instanceof Boolean && ((Boolean) actual) == expected.booleanValue();
        }
        if (expected.isTextual()) {
            why[0] = "string";
            return actual instanceof String && actual.equals(expected.textValue());
        }
        if (expected.isNumber()) {
            Object value = decode(expected);
            if (value instanceof Double) {
                return sameFloat((Double) value, actual, relTol, why);
            }
            why[0] = "int";
            BigInteger e = value instanceof BigInteger ? (BigInteger) value : BigInteger.valueOf((Long) value);
            if (actual instanceof Long) {
                return e.equals(BigInteger.valueOf((Long) actual));
            }
            return actual instanceof BigInteger && e.equals(actual);
        }
        if (expected.isArray()) {
            return sameSequence(expected, actual, relTol, why);
        }
        if (expected.isObject()) {
            List<Map.Entry<JsonNode, JsonNode>> entries = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> fields = expected.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> f = fields.next();
                entries.add(new AbstractMap.SimpleEntry<>(MAPPER.getNodeFactory().textNode(f.getKey()), f.getValue()));
            }
            return sameMapping(entries, actual, relTol, why);
        }
        why[0] = "unsupported";
        return false;
    }

    private static boolean sameFloat(double expected, Object actual, double relTol, String[] why) {
        why[0] = "float";
        if (!(actual instanceof Double)) {
            return false;
        }
        double d = (Double) actual;
        if (Double.isNaN(expected) || Double.isNaN(d)) {
            return Double.isNaN(expected) && Double.isNaN(d);
        }
        if (expected == d) {
            return true;
        }
        if (relTol > 0 && Math.abs(expected - d) <= relTol * Math.max(1e-3, Math.max(Math.abs(expected),
                Math.abs(d)))) {
            return true;
        }
        why[0] = "float " + expected + " vs " + d;
        return false;
    }

    private static boolean sameSequence(JsonNode expected, Object actual, double relTol, String[] why) {
        why[0] = "expected a list";
        if (actual == null || actual instanceof String || PythonText.mappingEntries(actual) != null) {
            return false;
        }
        List<Object> list = PythonText.sequenceItems(actual);
        if (list == null) {
            return false;
        }
        if (list.size() != expected.size()) {
            why[0] = "length " + expected.size() + " vs " + list.size();
            return false;
        }
        for (int i = 0; i < list.size(); i++) {
            String[] inner = new String[1];
            if (!same(expected.get(i), list.get(i), relTol, inner)) {
                why[0] = "[" + i + "]: " + inner[0];
                return false;
            }
        }
        return true;
    }

    private static boolean sameMapping(List<Map.Entry<JsonNode, JsonNode>> expected, Object actual, double relTol,
            String[] why) {
        why[0] = "expected a dict";
        List<Map.Entry<Object, Object>> entries = actual == null ? null : PythonText.mappingEntries(actual);
        if (entries == null && actual instanceof List) {
            // A list of entries stands for a dict with non-string keys.
            entries = new ArrayList<>();
            for (Object o : (List<?>) actual) {
                if (!(o instanceof Map.Entry)) {
                    return false;
                }
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) o;
                entries.add(new AbstractMap.SimpleEntry<>(e.getKey(), e.getValue()));
            }
        }
        if (entries == null) {
            return false;
        }
        if (entries.size() != expected.size()) {
            why[0] = "size " + expected.size() + " vs " + entries.size();
            return false;
        }
        for (int i = 0; i < entries.size(); i++) {
            String[] inner = new String[1];
            if (!same(expected.get(i).getKey(), entries.get(i).getKey(), 0, inner)) {
                why[0] = "key " + i + ": " + inner[0];
                return false;
            }
            if (!same(expected.get(i).getValue(), entries.get(i).getValue(), relTol, inner)) {
                why[0] = "[" + expected.get(i).getKey() + "]: " + inner[0];
                return false;
            }
        }
        return true;
    }

    /** A Java value as JSON-ish text, for messages and set comparison. */
    static String show(Object value) {
        value = PythonText.normalize(value);
        if (value == null) {
            return "null";
        }
        if (value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof String) {
            try {
                return MAPPER.writeValueAsString(value);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        }
        if (value instanceof Double) {
            double d = (Double) value;
            return Double.isFinite(d) ? PythonText.floatRepr(d) : "{\"$float\":\"" + PythonText.floatRepr(d) + "\"}";
        }
        if (value instanceof Long || value instanceof BigInteger) {
            return PythonText.str(value);
        }
        if (value instanceof OffsetDateTime) {
            return "{\"$dt\":\"" + PythonText.isoFormat((OffsetDateTime) value) + "\"}";
        }
        List<Map.Entry<Object, Object>> entries = PythonText.mappingEntries(value);
        if (entries != null) {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<Object, Object> e : entries) {
                parts.add(show(e.getKey()) + ":" + show(e.getValue()));
            }
            return "{" + String.join(",", parts) + "}";
        }
        List<Object> items = PythonText.sequenceItems(value);
        if (items != null) {
            List<String> parts = new ArrayList<>();
            for (Object o : items) {
                parts.add(show(o));
            }
            return "[" + String.join(",", parts) + "]";
        }
        return value.toString();
    }

    private static String shorten(String text) {
        return text.length() > 600 ? text.substring(0, 600) + "…" : text;
    }
}
