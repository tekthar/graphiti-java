// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/openai_generic_client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallKind;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.telemetry.GraphitiTelemetry;
import com.tekthar.graphiti.telemetry.Span;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;

/**
 * An LLM client for any OpenAI-compatible {@code /chat/completions} endpoint: OpenAI, vLLM, llama.cpp, Ollama,
 * DeepSeek, Together and others. Set {@link LLMConfig#getBaseUrl()} to the server, for example
 * {@code http://localhost:11434/v1} for Ollama.
 */
public class OpenAIGenericClient extends LLMClient {
    /** The default model, upstream's {@code DEFAULT_MODEL} in {@code openai_generic_client.py}. */
    public static final String DEFAULT_MODEL = "gpt-4.1-mini";

    /** The default output token limit; 16K suits local models. */
    public static final int DEFAULT_MAX_TOKENS = 16384;

    private final OpenAIApi client;
    private final StructuredOutputMode structuredOutputMode;

    /** A client from settings, in {@link StructuredOutputMode#JSON_SCHEMA} mode. */
    public OpenAIGenericClient(LLMConfig config) {
        this(config, false, null, DEFAULT_MAX_TOKENS, StructuredOutputMode.JSON_SCHEMA);
    }

    /** A client that sends requests through {@code client}, in the given mode. */
    public OpenAIGenericClient(LLMConfig config, OpenAIApi client, StructuredOutputMode structuredOutputMode) {
        this(config, false, client, DEFAULT_MAX_TOKENS, structuredOutputMode);
    }

    /**
     * Creates the client.
     *
     * @param config the settings; the API key falls back to {@code OPENAI_API_KEY}, the base URL to
     *     {@code OPENAI_BASE_URL}
     * @param cache must be {@code false}: caching isn't implemented for this client
     * @param client an API client to use instead of creating one from {@code config}; may be {@code null}
     * @param maxTokens the default output token limit
     * @param structuredOutputMode how to ask for structured output
     * @throws UnsupportedOperationException {@code cache} is {@code true}
     */
    public OpenAIGenericClient(LLMConfig config, boolean cache, OpenAIApi client, int maxTokens,
            StructuredOutputMode structuredOutputMode) {
        super(config, throwIfCache(cache), maxTokens);
        this.structuredOutputMode = Objects.requireNonNull(structuredOutputMode, "structuredOutputMode");
        this.client = client != null ? client
                : OpenAIApi.create(config != null ? config.getApiKey() : null,
                        config != null ? config.getBaseUrl() : null);
    }

    /** The API client the requests go through. */
    public OpenAIApi getClient() {
        return client;
    }

    /** How structured output is requested. */
    public StructuredOutputMode getStructuredOutputMode() {
        return structuredOutputMode;
    }

    /**
     * The {@code response_format} to send: native {@code json_schema} when there is a response model and the mode is
     * {@link StructuredOutputMode#JSON_SCHEMA}, otherwise {@code json_object}. The schema is sent without
     * {@code strict}, because strict mode needs a subset of JSON schema that general models don't meet; adherence is
     * best effort on OpenAI itself, while constrained-decoding servers still enforce it.
     */
    protected ObjectNode buildResponseFormat(Class<?> responseModel) {
        ObjectNode format = JsonNodeFactory.instance.objectNode();
        if (responseModel == null || structuredOutputMode == StructuredOutputMode.JSON_OBJECT) {
            format.put("type", "json_object");
            return format;
        }
        format.put("type", "json_schema");
        ObjectNode jsonSchema = format.putObject("json_schema");
        jsonSchema.put("name", ResponseModelSchema.getName(responseModel));
        jsonSchema.set("schema", ResponseModelSchema.getSchema(responseModel));
        return format;
    }

    @Override
    protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel, int maxTokens,
            ModelSize modelSize, String model, CancellationToken cancellationToken) {
        ArrayNode openAIMessages = OpenAIWire.toOpenAIMessages(messages);
        String resolvedModel = model != null ? model : (getModel() != null ? getModel() : DEFAULT_MODEL);
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.put("model", resolvedModel);
        body.set("messages", openAIMessages);
        if (getTemperature() != null) {
            body.put("temperature", getTemperature());
        }
        body.put("max_tokens", maxTokens);
        body.set("response_format", buildResponseFormat(responseModel));

        try {
            JsonNode response = client.chatCompletions(resolvedModel, body, cancellationToken);
            String result = OpenAIWire.getString(OpenAIWire.firstChoiceMessage(response), "content");
            // An empty body (refusal, length cut-off or a flaky endpoint) would otherwise fail as a cryptic JSON
            // error.
            if (result == null || result.isEmpty()) {
                throw new EmptyResponseException("LLM returned an empty response");
            }
            long[] usage = OpenAIWire.usage(response, "prompt_tokens", "completion_tokens");
            return new LLMClientResponse(parseJson(stripCodeFences(result)), usage[0], usage[1]);
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isRateLimit(e)) {
                throw new RateLimitException(RateLimitException.DEFAULT_MESSAGE, e);
            }
            ProviderLog.generationError(getLogger(), e);
            throw e;
        }
    }

    /**
     * Generates a response. In {@link StructuredOutputMode#JSON_OBJECT} mode the schema goes into the prompt, because
     * the API won't enforce it; in {@link StructuredOutputMode#JSON_SCHEMA} mode it doesn't. Transient errors are
     * retried with backoff (see {@link LLMClient#generateResponseWithRetry}).
     *
     * <p>graphiti-java change: as the base class, it asks the operation's model-call gate before the call and records
     * token usage in the running operation's {@link GraphitiCallContext} too (graphiti-net's override skips both).
     */
    @Override
    @SuppressWarnings("try") // The prompt scope is held for the call, not referenced.
    public JsonNode generateResponse(List<Message> messages, Class<?> responseModel, GenerateOptions options,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(messages, "messages");
        GenerateOptions opts = options != null ? options : GenerateOptions.DEFAULT;
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        applyAttributeExtractionPreamble(messages, opts.isAttributeExtraction());
        int resolvedMaxTokens = opts.getMaxTokens() != null ? opts.getMaxTokens() : getMaxTokens();
        String promptName = opts.getPromptName();

        if (responseModel != null && structuredOutputMode == StructuredOutputMode.JSON_OBJECT) {
            appendResponseSchema(messages, responseModel);
        }

        Message first = messages.get(0);
        first.setContent(first.getContent() + getExtractionLanguageInstruction(opts.getGroupId()));

        try (GraphitiCallContext.Scope promptScope = GraphitiCallContext.beginPrompt(promptName);
                Span span = startGenerateSpan(opts.getModelSize(), resolvedMaxTokens, promptName)) {
            GraphitiCallContext.ensureAllowed(ModelCallKind.LLM, promptName, token);
            try {
                LLMClientResponse response = generateResponseWithRetry(messages, responseModel, resolvedMaxTokens,
                        opts.getModelSize(), opts.getModel(), token);
                recordUsage(promptName, response);
                span.setOk();
                return response.getResponse();
            } catch (RuntimeException e) {
                GraphitiTelemetry.recordError(span, e);
                throw e;
            }
        }
    }

    private static boolean throwIfCache(boolean cache) {
        if (cache) {
            throw new UnsupportedOperationException("Caching is not implemented for OpenAI");
        }
        return false;
    }
}
