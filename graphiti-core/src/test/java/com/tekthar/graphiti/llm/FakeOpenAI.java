// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Llm/Fakes.cs (FakeOpenAI).

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Canned OpenAI API responses. */
public final class FakeOpenAI {
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private FakeOpenAI() {
    }

    public static String chatCompletion(String content) {
        return chatCompletion(content, 0, 0);
    }

    public static String chatCompletion(String content, long promptTokens, long completionTokens) {
        ObjectNode json = NODES.objectNode();
        json.put("id", "chatcmpl-test");
        json.put("object", "chat.completion");
        json.put("created", 0);
        json.put("model", "test-model");
        ObjectNode choice = json.putArray("choices").addObject();
        choice.put("index", 0);
        ObjectNode message = choice.putObject("message");
        message.put("role", "assistant");
        message.put("content", content);
        choice.put("finish_reason", "stop");
        ObjectNode usage = json.putObject("usage");
        usage.put("prompt_tokens", promptTokens);
        usage.put("completion_tokens", completionTokens);
        usage.put("total_tokens", promptTokens + completionTokens);
        return json.toString();
    }

    public static String response(String outputText) {
        return response(outputText, 0, 0, null);
    }

    public static String response(String outputText, long inputTokens, long outputTokens, String refusal) {
        ObjectNode part = NODES.objectNode();
        if (refusal == null) {
            part.put("type", "output_text");
            part.put("text", outputText);
            part.putArray("annotations");
        } else {
            part.put("type", "refusal");
            part.put("refusal", refusal);
        }
        ObjectNode json = NODES.objectNode();
        json.put("id", "resp-test");
        json.put("object", "response");
        json.put("status", "completed");
        ObjectNode item = json.putArray("output").addObject();
        item.put("type", "message");
        item.put("id", "msg-test");
        item.put("role", "assistant");
        item.put("status", "completed");
        ArrayNode content = item.putArray("content");
        content.add(part);
        ObjectNode usage = json.putObject("usage");
        usage.put("input_tokens", inputTokens);
        usage.put("output_tokens", outputTokens);
        usage.put("total_tokens", inputTokens + outputTokens);
        return json.toString();
    }

    public static String error(String message) {
        return error(message, "invalid_request_error");
    }

    public static String error(String message, String type) {
        ObjectNode json = NODES.objectNode();
        ObjectNode error = json.putObject("error");
        error.put("message", message);
        error.put("type", type);
        return json.toString();
    }
}
