// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Prompts/PromptFixtures.cs.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads the golden fixtures that {@code prompts/generate_prompt_fixtures.py} renders from the upstream sources with
 * real Python formatting.
 */
final class PromptFixtures {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
    private static JsonNode contexts;
    private static JsonNode renders;
    private static JsonNode schemas;

    private PromptFixtures() {
    }

    static synchronized List<String> contextNames() {
        List<String> names = new ArrayList<>();
        contexts().get("contexts").fieldNames().forEachRemaining(names::add);
        return names;
    }

    /** A context as plain Java values, built the way pipeline code will build them. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> context(String name) {
        return (Map<String, Object>) toJava(contexts().get("contexts").get(name));
    }

    /** The expected system and user text. */
    static String[] render(String contextName, String promptName) {
        JsonNode render = renders().get("renders").get(contextName).get(promptName);
        if (render == null) {
            throw new IllegalStateException("No render for " + contextName + "/" + promptName);
        }
        return new String[] {render.get("system").textValue(), render.get("user").textValue()};
    }

    /** Upstream model name to schema text. */
    static Map<String, String> responseSchemas() {
        Map<String, String> result = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = schemas().get("schemas").fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            result.put(field.getKey(), field.getValue().textValue());
        }
        return result;
    }

    /** JSON to Map/List/String/Long/BigInteger/Double/Boolean/null, with {"$datetime": ...} as OffsetDateTime. */
    private static Object toJava(JsonNode node) {
        if (node.isObject()) {
            if (node.size() == 1 && node.has("$datetime")) {
                return OffsetDateTime.parse(node.get("$datetime").textValue());
            }
            Map<String, Object> map = new LinkedHashMap<>();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                map.put(field.getKey(), toJava(field.getValue()));
            }
            return map;
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonNode item : node) {
                list.add(toJava(item));
            }
            return list;
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (node.isIntegralNumber()) {
            return node.canConvertToLong() ? (Object) node.longValue() : node.bigIntegerValue();
        }
        if (node.isNumber()) {
            return node.doubleValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        return null;
    }

    private static synchronized JsonNode contexts() {
        if (contexts == null) {
            contexts = load("prompt_contexts.json");
        }
        return contexts;
    }

    private static synchronized JsonNode renders() {
        if (renders == null) {
            renders = load("prompt_renders.json");
        }
        return renders;
    }

    private static synchronized JsonNode schemas() {
        if (schemas == null) {
            schemas = load("response_schemas.json");
        }
        return schemas;
    }

    private static JsonNode load(String fileName) {
        try (InputStream in = PromptFixtures.class.getResourceAsStream("/prompts/" + fileName)) {
            if (in == null) {
                throw new IllegalStateException("Missing fixture " + fileName);
            }
            return MAPPER.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
