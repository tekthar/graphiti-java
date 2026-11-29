// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/openai_client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import java.util.Objects;

/**
 * The default LLM client: OpenAI, over its REST API. Structured output uses the Responses API with a strict JSON
 * schema; plain JSON calls use chat completions in JSON mode.
 *
 * <p>The default model is {@link BaseOpenAIClient#DEFAULT_MODEL} ({@code gpt-6-luna}), which may not be available on
 * your account. Set {@link LLMConfig#getModel()} and {@link LLMConfig#getSmallModel()} to models you can use.
 */
public class OpenAIClient extends BaseOpenAIClient {
    private final OpenAIApi client;

    /** A client with default settings; the API key comes from {@code OPENAI_API_KEY}. */
    public OpenAIClient() {
        this(null, null);
    }

    /** A client from settings. The API key falls back to {@code OPENAI_API_KEY}, the base URL to {@code OPENAI_BASE_URL}. */
    public OpenAIClient(LLMConfig config) {
        this(config, null);
    }

    /** A client that sends requests through {@code client} instead of one created from {@code config}. */
    public OpenAIClient(LLMConfig config, OpenAIApi client) {
        this(config, false, client, LLMConfig.DEFAULT_MAX_TOKENS, DEFAULT_REASONING, DEFAULT_VERBOSITY);
    }

    /**
     * Creates the client.
     *
     * @param config the settings; the API key falls back to {@code OPENAI_API_KEY}, the base URL to
     *     {@code OPENAI_BASE_URL}
     * @param cache must be {@code false}: caching isn't implemented for OpenAI clients
     * @param client an API client to use instead of creating one from {@code config}; may be {@code null}
     * @param maxTokens the default output token limit
     * @param reasoning the reasoning effort for reasoning models; {@link #DEFAULT_REASONING} picks one per model
     * @param verbosity the verbosity for reasoning models
     */
    public OpenAIClient(LLMConfig config, boolean cache, OpenAIApi client, int maxTokens, String reasoning,
            String verbosity) {
        super(config, cache, maxTokens, reasoning, verbosity);
        this.client = client != null ? client
                : OpenAIApi.create(config != null ? config.getApiKey() : null,
                        config != null ? config.getBaseUrl() : null);
    }

    /** The API client the requests go through. */
    public OpenAIApi getClient() {
        return client;
    }

    /**
     * Creates a structured completion with the Responses API, as upstream's {@code responses.parse}. Reasoning models
     * get a reasoning effort and verbosity instead of a temperature.
     */
    @Override
    protected JsonNode createStructuredCompletion(String model, ArrayNode messages, Double temperature, int maxTokens,
            Class<?> responseModel, String reasoning, String verbosity, CancellationToken cancellationToken) {
        Objects.requireNonNull(model, "model");
        boolean isReasoningModel = isReasoningModel(model);
        ObjectNode text = JsonNodeFactory.instance.objectNode();
        text.set("format", strictJsonSchemaFormat(responseModel));
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.put("model", model);
        body.set("input", messages.deepCopy());
        body.put("max_output_tokens", maxTokens);
        body.set("text", text);

        if (!isReasoningModel && temperature != null) {
            body.put("temperature", temperature);
        }

        // 'auto' resolves to a per-model effort; an empty string is never sent.
        String effort = resolveReasoningEffort(model, reasoning);
        if (isReasoningModel && effort != null && !effort.isEmpty()) {
            body.putObject("reasoning").put("effort", effort);
        }

        if (isReasoningModel && verbosity != null) {
            text.put("verbosity", verbosity);
        }

        ObjectNode cacheOptions = promptCacheOptions(model);
        if (cacheOptions != null) {
            body.set("prompt_cache_options", cacheOptions);
        }

        return client.responses(body, cancellationToken);
    }

    /**
     * Creates a chat completion in JSON mode. Reasoning models get no temperature and use
     * {@code max_completion_tokens}.
     */
    @Override
    protected JsonNode createCompletion(String model, ArrayNode messages, Double temperature, int maxTokens,
            Class<?> responseModel, CancellationToken cancellationToken) {
        Objects.requireNonNull(model, "model");
        boolean isReasoningModel = isReasoningModel(model);
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.put("model", model);
        body.set("messages", messages.deepCopy());
        body.put(chatTokenLimitName(model), maxTokens);
        body.putObject("response_format").put("type", "json_object");

        if (!isReasoningModel && temperature != null) {
            body.put("temperature", temperature);
        }

        ObjectNode cacheOptions = promptCacheOptions(model);
        if (cacheOptions != null) {
            body.set("prompt_cache_options", cacheOptions);
        }

        return client.chatCompletions(model, body, cancellationToken);
    }
}
