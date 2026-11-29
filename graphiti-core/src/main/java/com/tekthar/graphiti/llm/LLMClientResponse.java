// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/** What a provider call returned: the parsed JSON and the tokens it used. */
public final class LLMClientResponse {
    private final JsonNode response;
    private final long inputTokens;
    private final long outputTokens;

    /** A response with no token counts. */
    public LLMClientResponse(JsonNode response) {
        this(response, 0, 0);
    }

    /**
     * Creates the response.
     *
     * @param response the parsed JSON response
     * @param inputTokens input tokens used, or 0 if the provider didn't say
     * @param outputTokens output tokens used, or 0 if the provider didn't say
     */
    public LLMClientResponse(JsonNode response, long inputTokens, long outputTokens) {
        this.response = Objects.requireNonNull(response, "response");
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
    }

    /** The parsed JSON response. */
    public JsonNode getResponse() {
        return response;
    }

    /** Input tokens used, or 0 if the provider didn't say. */
    public long getInputTokens() {
        return inputTokens;
    }

    /** Output tokens used, or 0 if the provider didn't say. */
    public long getOutputTokens() {
        return outputTokens;
    }
}
