// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Llm/OpenAIWire.cs (a graphiti-net addition).

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.prompts.Message;
import java.util.ArrayList;
import java.util.List;

/**
 * Helpers shared by the OpenAI clients: requests are built as JSON so the wire format matches what upstream's Python
 * SDK sends, field for field, and responses are read from JSON.
 */
final class OpenAIWire {
    private OpenAIWire() {
    }

    /** Converts messages to chat format, cleaning each. Like upstream, only user and system messages are sent. */
    static ArrayNode toOpenAIMessages(List<Message> messages) {
        ArrayNode result = JsonNodeFactory.instance.arrayNode();
        for (Message m : messages) {
            m.setContent(LLMClient.cleanInput(m.getContent()));
            if ("user".equals(m.getRole()) || "system".equals(m.getRole())) {
                ObjectNode item = result.addObject();
                item.put("role", m.getRole());
                item.put("content", m.getContent());
            }
        }
        return result;
    }

    /** The Responses API's {@code output_text}: the text of every {@code output_text} part, joined. */
    static String outputText(JsonNode response) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode part : responseContentParts(response)) {
            if ("output_text".equals(part.path("type").textValue()) && part.path("text").isTextual()) {
                sb.append(part.path("text").textValue());
            }
        }
        return sb.toString();
    }

    /** The refusal text in a Responses API response, if the model refused. */
    static String refusal(JsonNode response) {
        for (JsonNode part : responseContentParts(response)) {
            if ("refusal".equals(part.path("type").textValue()) && part.path("refusal").isTextual()) {
                return part.path("refusal").textValue();
            }
        }
        return null;
    }

    private static List<JsonNode> responseContentParts(JsonNode response) {
        List<JsonNode> parts = new ArrayList<>();
        JsonNode output = response.path("output");
        if (!output.isArray()) {
            return parts;
        }
        for (JsonNode item : output) {
            if ("message".equals(item.path("type").textValue()) && item.path("content").isArray()) {
                for (JsonNode part : item.path("content")) {
                    parts.add(part);
                }
            }
        }
        return parts;
    }

    /** The first choice's message in a chat completion, or {@code null}. */
    static JsonNode firstChoiceMessage(JsonNode completion) {
        JsonNode choices = completion.path("choices");
        if (!choices.isArray() || choices.size() == 0) {
            return null;
        }
        JsonNode message = choices.get(0).get("message");
        return message == null || message.isNull() ? null : message;
    }

    /** A string property, or {@code null} if it is missing or not a string. */
    static String getString(JsonNode element, String name) {
        if (element == null || !element.isObject()) {
            return null;
        }
        JsonNode value = element.get(name);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    /** Reads {@code usage.{inputName}} and {@code usage.{outputName}}, defaulting to 0. */
    static long[] usage(JsonNode response, String inputName, String outputName) {
        JsonNode usage = response.path("usage");
        if (!usage.isObject()) {
            return new long[] {0, 0};
        }
        return new long[] {readLong(usage, inputName), readLong(usage, outputName)};
    }

    private static long readLong(JsonNode obj, String name) {
        JsonNode value = obj.get(name);
        return value != null && value.isIntegralNumber() && value.canConvertToLong() ? value.longValue() : 0;
    }
}
