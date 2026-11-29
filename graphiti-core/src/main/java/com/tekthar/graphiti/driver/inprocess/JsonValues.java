// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/JsonValues.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.inprocess;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.reflect.Array;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Normalises attribute and metadata values to JSON-shaped Java values, the way a database storing them as JSON would
 * return them: {@link String}, {@link Long}, {@link Double}, {@link Boolean}, {@code null}, {@link LinkedHashMap} of
 * {@link String} to {@link Object}, and {@link ArrayList} of {@link Object}.
 */
public final class JsonValues {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * How timestamps are written: ISO 8601 with the shortest fraction and a {@code +00:00}-style offset, as .NET's
     * {@code System.Text.Json} writes a {@code DateTimeOffset}.
     */
    public static final DateTimeFormatter TIMESTAMP_FORMAT = new DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
            .appendOffset("+HH:MM", "+00:00")
            .toFormatter();

    private JsonValues() {
    }

    /** A normalised deep copy of a map, or {@code null}. */
    public static Map<String, Object> normalize(Map<String, ?> values) {
        if (values == null) {
            return null;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            result.put(entry.getKey(), normalizeValue(entry.getValue()));
        }
        return result;
    }

    /** A normalised deep copy of one value. */
    public static Object normalizeValue(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Long
                || value instanceof Double) {
            return value;
        }
        if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).longValue();
        }
        if (value instanceof Float) {
            // As .NET: the float's shortest decimal form, so 0.1f becomes 0.1.
            return Double.parseDouble(value.toString());
        }
        if (value instanceof Character) {
            return value.toString();
        }
        if (value instanceof JsonNode) {
            return fromNode((JsonNode) value);
        }
        if (value instanceof Map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                result.put(String.valueOf(entry.getKey()), normalizeValue(entry.getValue()));
            }
            return result;
        }
        if (value instanceof Iterable) {
            List<Object> result = new ArrayList<>();
            for (Object item : (Iterable<?>) value) {
                result.add(normalizeValue(item));
            }
            return result;
        }
        if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            List<Object> result = new ArrayList<>(length);
            for (int i = 0; i < length; i++) {
                result.add(normalizeValue(Array.get(value, i)));
            }
            return result;
        }
        if (value instanceof OffsetDateTime) {
            return TIMESTAMP_FORMAT.format((OffsetDateTime) value);
        }
        if (value instanceof ZonedDateTime) {
            return TIMESTAMP_FORMAT.format(((ZonedDateTime) value).toOffsetDateTime());
        }
        if (value instanceof TemporalAccessor) {
            // Jackson without its JSR-310 module cannot serialise java.time values; use their ISO form.
            return value.toString();
        }
        return fromNode(MAPPER.valueToTree(value));
    }

    /** Converts a Jackson tree to normalised values. */
    public static Object fromNode(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            return node.isIntegralNumber() && node.canConvertToLong() ? (Object) node.longValue() : node.doubleValue();
        }
        if (node.isArray()) {
            List<Object> result = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                result.add(fromNode(item));
            }
            return result;
        }
        if (node.isObject()) {
            Map<String, Object> result = new LinkedHashMap<>();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                result.put(field.getKey(), fromNode(field.getValue()));
            }
            return result;
        }
        if (node.isBinary()) {
            return node.asText();
        }
        throw new UnsupportedOperationException("JSON value kind " + node.getNodeType());
    }

    /** Converts a number-like value to {@code double}, or {@code null} if it is not one. */
    public static Double asNumber(Object value) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof JsonNode && ((JsonNode) value).isNumber()) {
            return ((JsonNode) value).doubleValue();
        }
        return null;
    }

    /**
     * Equality as JSON values: numbers by value ({@code 1} equals {@code 1.0}), everything else by its JSON form
     * (strings exactly, booleans, {@code null}, maps and lists structurally).
     */
    public static boolean jsonEquals(Object stored, Object expected) {
        Double a = asNumber(stored);
        Double b = asNumber(expected);
        if (a != null && b != null) {
            return a.doubleValue() == b.doubleValue() || (a.isNaN() && b.isNaN());
        }
        if (a != null || b != null) {
            return false;
        }
        return toJson(normalizeValue(stored)).equals(toJson(normalizeValue(expected)));
    }

    /** Serialises a normalised value to JSON text. */
    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("The value cannot be written as JSON.", e);
        }
    }
}
