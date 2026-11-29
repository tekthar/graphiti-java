// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.driver.inprocess.JsonValues;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How values are stored in Active Objects columns, which hold only portable types: strings, long integers and
 * unlimited text.
 *
 * <ul>
 * <li>Timestamps: microseconds since the epoch in a {@code BIGINT}, so they compare as instants in SQL and keep
 * microsecond precision on every database.</li>
 * <li>Lists and maps: JSON text.</li>
 * <li>Embeddings: {@code f32:} followed by the base64 of the float32 values, little-endian. The prefix keeps an empty
 * vector distinct from {@code NULL} on Oracle, which stores an empty string as {@code NULL}.</li>
 * <li>Required text: Oracle returns {@code NULL} for an empty string, so {@code NULL} reads back as {@code ""}.</li>
 * </ul>
 */
final class Columns {
    /** The prefix of an encoded embedding. */
    static final String VECTOR_PREFIX = "f32:";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<List<String>>() {
    };

    private Columns() {
    }

    /** Microseconds since the epoch; finer precision is dropped. */
    static long micros(OffsetDateTime value) {
        Instant instant = value.toInstant();
        return Math.addExact(Math.multiplyExact(instant.getEpochSecond(), 1_000_000L), instant.getNano() / 1_000);
    }

    /** As {@link #micros(OffsetDateTime)}, or {@code null}. */
    static Long microsOrNull(OffsetDateTime value) {
        return value == null ? null : micros(value);
    }

    /** The UTC time for microseconds since the epoch. */
    static OffsetDateTime time(long micros) {
        return Instant.ofEpochSecond(Math.floorDiv(micros, 1_000_000L), Math.floorMod(micros, 1_000_000L) * 1_000L)
                .atOffset(ZoneOffset.UTC);
    }

    /** As {@link #time(long)}, or {@code null}. */
    static OffsetDateTime timeOrNull(Long micros) {
        return micros == null ? null : time(micros);
    }

    /** Text that may have come back {@code NULL} for an empty string. */
    static String text(String value) {
        return value == null ? "" : value;
    }

    /** Encodes a vector, or returns {@code null}. */
    static String encodeVector(float[] vector) {
        if (vector == null) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) {
            buffer.putFloat(v);
        }
        return VECTOR_PREFIX + Base64.getEncoder().encodeToString(buffer.array());
    }

    /** Decodes a vector written by {@link #encodeVector}, or returns {@code null}. */
    static float[] decodeVector(String text) {
        if (text == null) {
            return null;
        }
        if (!text.startsWith(VECTOR_PREFIX)) {
            throw new IllegalStateException("Unknown embedding encoding in an Active Objects column.");
        }
        byte[] bytes = Base64.getDecoder().decode(text.substring(VECTOR_PREFIX.length()));
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        float[] vector = new float[bytes.length / Float.BYTES];
        for (int i = 0; i < vector.length; i++) {
            vector[i] = buffer.getFloat();
        }
        return vector;
    }

    /** A list of strings as a JSON array ({@code null} as an empty array). */
    static String stringList(List<String> values) {
        return write(values == null ? new ArrayList<String>() : values);
    }

    /** A JSON array of strings as a list ({@code NULL} as an empty list). */
    static List<String> stringList(String json) {
        if (json == null || json.isEmpty()) {
            return new ArrayList<>();
        }
        try {
            List<String> values = MAPPER.readValue(json, STRING_LIST);
            return values == null ? new ArrayList<>() : new ArrayList<>(values);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A list column does not hold a JSON array.", e);
        }
    }

    /** JSON-shaped values as a JSON object, or {@code null} for {@code null}. */
    static String valueMap(Map<String, Object> values) {
        return values == null ? null : JsonValues.toJson(JsonValues.normalize(values));
    }

    /**
     * A JSON object as normalised values ({@link JsonValues}), or {@code null} for {@code NULL}.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> valueMap(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(json);
            if (node == null || node.isNull()) {
                return null;
            }
            Object value = JsonValues.fromNode(node);
            if (!(value instanceof Map)) {
                throw new IllegalStateException("A map column does not hold a JSON object.");
            }
            return (Map<String, Object>) value;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A map column does not hold JSON.", e);
        }
    }

    /** As {@link #valueMap(String)}, with an empty map for {@code NULL}. */
    static Map<String, Object> valueMapOrEmpty(String json) {
        Map<String, Object> values = valueMap(json);
        return values == null ? new LinkedHashMap<>() : values;
    }

    private static String write(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("The value cannot be written as JSON.", e);
        }
    }
}
