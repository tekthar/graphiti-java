// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/azure_openai_client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiException;
import java.util.Objects;

/**
 * An LLM client for Azure OpenAI. Pass an {@link OpenAIApi} built with {@link OpenAIApi.Builder#azure} (deployment
 * URLs) or {@link OpenAIApi.Builder#azureV1} (Azure's v1 endpoint). Model names are deployment names.
 */
public class AzureOpenAILLMClient extends BaseOpenAIClient {
    private final OpenAIApi client;

    /** A client with the default token limit and no reasoning effort or verbosity. */
    public AzureOpenAILLMClient(OpenAIApi azureClient, LLMConfig config) {
        this(azureClient, config, LLMConfig.DEFAULT_MAX_TOKENS, null, null);
    }

    /**
     * Creates the client.
     *
     * @param azureClient the API client for the Azure resource
     * @param config the settings: deployment names, temperature
     * @param maxTokens the default output token limit
     * @param reasoning the reasoning effort for reasoning models, or {@code null}
     * @param verbosity the verbosity for reasoning models, or {@code null}
     */
    public AzureOpenAILLMClient(OpenAIApi azureClient, LLMConfig config, int maxTokens, String reasoning,
            String verbosity) {
        super(config, false, maxTokens, reasoning, verbosity);
        this.client = Objects.requireNonNull(azureClient, "azureClient");
    }

    /** The API client the requests go through. */
    public OpenAIApi getClient() {
        return client;
    }

    /**
     * Creates a structured completion: the Responses API for reasoning models, and chat completions with a strict
     * {@code json_schema} response format for other models, because Azure's v1 endpoint doesn't fully support the
     * Responses API for them.
     */
    @Override
    protected JsonNode createStructuredCompletion(String model, ArrayNode messages, Double temperature, int maxTokens,
            Class<?> responseModel, String reasoning, String verbosity, CancellationToken cancellationToken) {
        Objects.requireNonNull(model, "model");
        if (supportsReasoningFeatures(model)) {
            ObjectNode text = JsonNodeFactory.instance.objectNode();
            text.set("format", strictJsonSchemaFormat(responseModel));
            ObjectNode body = JsonNodeFactory.instance.objectNode();
            body.put("model", model);
            body.set("input", messages.deepCopy());
            body.put("max_output_tokens", maxTokens);
            body.set("text", text);

            String effort = resolveReasoningEffort(model, reasoning);
            if (effort != null && !effort.isEmpty()) {
                body.putObject("reasoning").put("effort", effort);
            }
            if (verbosity != null && !verbosity.isEmpty()) {
                text.put("verbosity", verbosity);
            }
            return client.responses(body, cancellationToken);
        }

        ObjectNode format = strictJsonSchemaFormat(responseModel);
        ObjectNode chatBody = JsonNodeFactory.instance.objectNode();
        chatBody.put("model", model);
        chatBody.set("messages", messages.deepCopy());
        chatBody.put("max_tokens", maxTokens);
        ObjectNode responseFormat = chatBody.putObject("response_format");
        responseFormat.put("type", "json_schema");
        ObjectNode jsonSchema = responseFormat.putObject("json_schema");
        jsonSchema.set("name", format.get("name").deepCopy());
        jsonSchema.set("schema", format.get("schema").deepCopy());
        jsonSchema.put("strict", true);
        if (temperature != null) {
            chatBody.put("temperature", temperature);
        }
        return client.chatCompletions(model, chatBody, cancellationToken);
    }

    /**
     * Creates a chat completion in JSON mode. Reasoning models get no temperature and use
     * {@code max_completion_tokens}.
     */
    @Override
    protected JsonNode createCompletion(String model, ArrayNode messages, Double temperature, int maxTokens,
            Class<?> responseModel, CancellationToken cancellationToken) {
        Objects.requireNonNull(model, "model");
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.put("model", model);
        body.set("messages", messages.deepCopy());
        body.put(chatTokenLimitName(model), maxTokens);
        body.putObject("response_format").put("type", "json_object");
        if (!supportsReasoningFeatures(model) && temperature != null) {
            body.put("temperature", temperature);
        }
        return client.chatCompletions(model, body, cancellationToken);
    }

    /** Parses either a chat completion (non-reasoning models) or a Responses API response. */
    @Override
    protected LLMClientResponse handleStructuredResponse(JsonNode response) {
        JsonNode message = OpenAIWire.firstChoiceMessage(response);
        if (message != null) {
            long[] usage = OpenAIWire.usage(response, "prompt_tokens", "completion_tokens");
            String content = OpenAIWire.getString(message, "content");
            if (content != null && !content.isEmpty()) {
                return new LLMClientResponse(parseJson(content), usage[0], usage[1]);
            }
            String refusal = OpenAIWire.getString(message, "refusal");
            if (refusal != null && !refusal.isEmpty()) {
                throw new RefusalException(refusal);
            }
            throw new GraphitiException("Invalid response from LLM: " + response);
        }
        return super.handleStructuredResponse(response);
    }

    /** Whether the model takes reasoning and verbosity options. */
    protected static boolean supportsReasoningFeatures(String model) {
        return isReasoningModel(model);
    }
}
