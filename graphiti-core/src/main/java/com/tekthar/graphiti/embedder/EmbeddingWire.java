// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: builds embeddings requests and reads their responses, which graphiti-net leaves to the
// OpenAI .NET SDK.

package com.tekthar.graphiti.embedder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.GraphitiException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** The {@code /embeddings} request and response. */
final class EmbeddingWire {
    private EmbeddingWire() {
    }

    /** {@code {"input": [...], "model": ...}}. No {@code dimensions} parameter is sent, as upstream. */
    static ObjectNode request(String model, List<String> inputs) {
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        ArrayNode input = body.putArray("input");
        for (String text : inputs) {
            input.add(text);
        }
        body.put("model", model);
        return body;
    }

    /** {@code {"input": "...", "model": ...}}. */
    static ObjectNode request(String model, String inputData) {
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.put("input", inputData);
        body.put("model", model);
        return body;
    }

    /** The embeddings in a response, in {@code index} order. Reads float arrays and base64 encodings. */
    static List<float[]> embeddings(JsonNode response) {
        JsonNode data = response.path("data");
        if (!data.isArray()) {
            throw new GraphitiException("Invalid embeddings response: no data");
        }
        List<JsonNode> items = new ArrayList<>();
        data.forEach(items::add);
        items.sort((a, b) -> Integer.compare(a.path("index").asInt(), b.path("index").asInt()));
        List<float[]> result = new ArrayList<>(items.size());
        for (JsonNode item : items) {
            JsonNode embedding = item.path("embedding");
            if (embedding.isArray()) {
                float[] values = new float[embedding.size()];
                for (int i = 0; i < values.length; i++) {
                    values[i] = (float) embedding.get(i).doubleValue();
                }
                result.add(values);
            } else if (embedding.isTextual()) {
                ByteBuffer buffer = ByteBuffer.wrap(Base64.getDecoder().decode(embedding.textValue()))
                        .order(ByteOrder.LITTLE_ENDIAN);
                float[] values = new float[buffer.remaining() / Float.BYTES];
                buffer.asFloatBuffer().get(values);
                result.add(values);
            } else {
                throw new GraphitiException("Invalid embeddings response: no embedding");
            }
        }
        return result;
    }
}
