// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/openai_base_client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.GraphitiException;
import com.tekthar.graphiti.ModelCallKind;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.telemetry.GraphitiTelemetry;
import com.tekthar.graphiti.telemetry.Span;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared logic of the OpenAI and Azure OpenAI clients: model selection, reasoning-model handling, response parsing
 * and a retry loop that tells the model what was wrong with its previous answer.
 */
public abstract class BaseOpenAIClient extends LLMClient {
    /**
     * The default model, upstream's {@code DEFAULT_MODEL}. {@code gpt-6-luna} may not be available on every OpenAI
     * account; set {@link LLMConfig#getModel()} to a model you can use if it isn't.
     */
    public static final String DEFAULT_MODEL = "gpt-6-luna";

    /** The default small model, upstream's {@code DEFAULT_SMALL_MODEL}. Same caveat as {@link #DEFAULT_MODEL}. */
    public static final String DEFAULT_SMALL_MODEL = "gpt-6-luna";

    /**
     * A sentinel meaning "pick a reasoning effort for the model" (see {@link #resolveReasoningEffort}). It is never
     * sent to the API.
     */
    public static final String DEFAULT_REASONING = "auto";

    /** The default verbosity for reasoning models. */
    public static final String DEFAULT_VERBOSITY = "low";

    /** How many times the retry loop asks the model again after an invalid answer. */
    public static final int MAX_RETRIES = 2;

    private static final Pattern GPT_VERSION = Pattern.compile("^gpt-(\\d+)");
    private static final Pattern GPT_MAJOR_MINOR = Pattern.compile("^gpt-(\\d+)(?:\\.(\\d+))?");

    private final String reasoning;
    private final String verbosity;

    /**
     * Creates the client.
     *
     * @param config the settings; {@code null} means defaults
     * @param cache must be {@code false}: caching isn't implemented for OpenAI clients
     * @param maxTokens the default output token limit; overrides {@link LLMConfig#getMaxTokens()}
     * @param reasoning the reasoning effort for reasoning models, {@link #DEFAULT_REASONING} to pick one per model, or
     *     {@code null} to not send one
     * @param verbosity the verbosity for reasoning models, or {@code null} to not send one
     * @throws UnsupportedOperationException {@code cache} is {@code true}
     */
    protected BaseOpenAIClient(LLMConfig config, boolean cache, int maxTokens, String reasoning, String verbosity) {
        super(config, throwIfCache(cache), maxTokens);
        this.reasoning = reasoning;
        this.verbosity = verbosity;
    }

    /** The reasoning effort setting. */
    public String getReasoning() {
        return reasoning;
    }

    /** The verbosity setting. */
    public String getVerbosity() {
        return verbosity;
    }

    /** Calls the chat completions API in JSON mode. Returns the raw response. */
    protected abstract JsonNode createCompletion(String model, ArrayNode messages, Double temperature, int maxTokens,
            Class<?> responseModel, CancellationToken cancellationToken);

    /** Calls the API with structured output for {@code responseModel}. Returns the raw response. */
    protected abstract JsonNode createStructuredCompletion(String model, ArrayNode messages, Double temperature,
            int maxTokens, Class<?> responseModel, String reasoning, String verbosity,
            CancellationToken cancellationToken);

    /** The model to use: {@code model} if given, else the configured model for the size. */
    protected String getModelForSize(ModelSize modelSize, String model) {
        if (model != null) {
            return model;
        }
        if (modelSize == ModelSize.SMALL) {
            return getSmallModel() != null ? getSmallModel() : DEFAULT_SMALL_MODEL;
        }
        return getModel() != null ? getModel() : DEFAULT_MODEL;
    }

    /** Whether a model is a reasoning model: o1 and o3, and GPT models from major version 5. */
    public static boolean isReasoningModel(String model) {
        Objects.requireNonNull(model, "model");
        if (model.startsWith("o1") || model.startsWith("o3")) {
            return true;
        }
        Matcher version = GPT_VERSION.matcher(model);
        return version.find() && Integer.parseInt(version.group(1)) >= 5;
    }

    /**
     * The {@code prompt_cache_options} to send, or {@code null}. gpt-6 writes prompts of 1,024+ tokens to the cache by
     * default at 1.25x the input rate; explicit mode without a breakpoint writes nothing. Other models reject the
     * field.
     */
    public static ObjectNode promptCacheOptions(String model) {
        Objects.requireNonNull(model, "model");
        if (!model.startsWith("gpt-6")) {
            return null;
        }
        ObjectNode options = JsonNodeFactory.instance.objectNode();
        options.put("mode", "explicit");
        return options;
    }

    /**
     * The reasoning effort to send. {@link #DEFAULT_REASONING} picks {@code none} for GPT 5.1 and later and
     * {@code minimal} otherwise; any other value, including {@code null}, passes through unchanged.
     */
    public static String resolveReasoningEffort(String model, String reasoning) {
        Objects.requireNonNull(model, "model");
        if (!DEFAULT_REASONING.equals(reasoning)) {
            return reasoning;
        }
        Matcher version = GPT_MAJOR_MINOR.matcher(model);
        if (version.find()) {
            int major = Integer.parseInt(version.group(1));
            Integer minor = version.group(2) != null ? Integer.valueOf(version.group(2)) : null;
            if (major > 5 || (major == 5 && minor != null && minor >= 1)) {
                return "none";
            }
        }
        return "minimal";
    }

    /**
     * Parses a structured (Responses API) response.
     *
     * @throws RefusalException the model refused
     */
    protected LLMClientResponse handleStructuredResponse(JsonNode response) {
        String text = OpenAIWire.outputText(response);
        long[] usage = OpenAIWire.usage(response, "input_tokens", "output_tokens");
        if (!text.isEmpty()) {
            return new LLMClientResponse(parseJson(text), usage[0], usage[1]);
        }
        String refusal = OpenAIWire.refusal(response);
        if (refusal != null && !refusal.isEmpty()) {
            throw new RefusalException(refusal);
        }
        throw new GraphitiException("Invalid response from LLM: " + response);
    }

    /** Parses a JSON-mode chat completion. An empty answer reads as {@code {}}, as upstream. */
    protected LLMClientResponse handleJsonResponse(JsonNode response) {
        String content = OpenAIWire.getString(OpenAIWire.firstChoiceMessage(response), "content");
        long[] usage = OpenAIWire.usage(response, "prompt_tokens", "completion_tokens");
        return new LLMClientResponse(parseJson(content == null || content.isEmpty() ? "{}" : content), usage[0],
                usage[1]);
    }

    @Override
    protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel, int maxTokens,
            ModelSize modelSize, String model, CancellationToken cancellationToken) {
        ArrayNode openAIMessages = OpenAIWire.toOpenAIMessages(messages);
        String resolvedModel = getModelForSize(modelSize, model);
        int limit = maxTokens > 0 ? maxTokens : getMaxTokens();
        try {
            if (responseModel != null) {
                JsonNode response = createStructuredCompletion(resolvedModel, openAIMessages, getTemperature(), limit,
                        responseModel, reasoning, verbosity, cancellationToken);
                return handleStructuredResponse(response);
            }
            JsonNode response = createCompletion(resolvedModel, openAIMessages, getTemperature(), limit, null,
                    cancellationToken);
            return handleJsonResponse(response);
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            if (isRateLimit(e)) {
                throw new RateLimitException(RateLimitException.DEFAULT_MESSAGE, e);
            }
            if (e instanceof ApiStatusException && ((ApiStatusException) e).getStatusCode() == 401) {
                ProviderLog.authenticationError(getLogger(), e);
                throw e;
            }
            if (e instanceof ApiConnectionException) {
                ProviderLog.connectionError(getLogger(), e);
            } else {
                ProviderLog.generationError(getLogger(), e);
            }
            throw e;
        }
    }

    /**
     * Generates a response. Unlike the base class, OpenAI clients use native structured output instead of putting the
     * schema in the prompt, and on an invalid answer ask the model again (up to {@link #MAX_RETRIES} times) with a
     * message describing the error. Rate limits, refusals, and server or connection errors are not retried here; the
     * HTTP client retries the latter itself.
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

        Message first = messages.get(0);
        first.setContent(first.getContent() + getExtractionLanguageInstruction(opts.getGroupId()));

        try (GraphitiCallContext.Scope promptScope = GraphitiCallContext.beginPrompt(promptName);
                Span span = startGenerateSpan(opts.getModelSize(), resolvedMaxTokens, promptName)) {
            GraphitiCallContext.ensureAllowed(ModelCallKind.LLM, promptName, token);
            int retryCount = 0;
            while (true) {
                try {
                    LLMClientResponse response = generateResponseCore(messages, responseModel, resolvedMaxTokens,
                            opts.getModelSize(), opts.getModel(), token);
                    recordUsage(promptName, response);
                    span.setOk();
                    return response.getResponse();
                } catch (RuntimeException e) {
                    if (e instanceof RateLimitException || e instanceof RefusalException
                            || e instanceof CancellationException || isServerOrConnectionError(e)) {
                        GraphitiTelemetry.recordError(span, e);
                        throw e;
                    }
                    if (retryCount >= MAX_RETRIES) {
                        ProviderLog.maxRetriesExceeded(getLogger(), e, MAX_RETRIES);
                        GraphitiTelemetry.recordError(span, e);
                        throw e;
                    }
                    retryCount++;
                    String errorContext = "The previous response attempt was invalid. "
                            + "Error type: " + e.getClass().getSimpleName() + ". "
                            + "Error details: " + e.getMessage() + ". "
                            + "Please try again with a valid response, ensuring the output matches "
                            + "the expected format and constraints.";
                    messages.add(new Message("user", errorContext));
                    ProviderLog.retryingAfterApplicationError(getLogger(), e, retryCount, MAX_RETRIES);
                }
            }
        }
    }

    /** Builds the {@code text.format} for strict structured output, as {@code responses.parse} does. */
    protected static ObjectNode strictJsonSchemaFormat(Class<?> responseModel) {
        ObjectNode format = JsonNodeFactory.instance.objectNode();
        format.put("type", "json_schema");
        format.put("name", ResponseModelSchema.getName(responseModel));
        format.set("schema", ResponseModelSchema.toStrictSchema(ResponseModelSchema.getSchema(responseModel)));
        format.put("strict", true);
        return format;
    }

    /**
     * The name of the output token limit for chat completions. Reasoning models reject {@code max_tokens}.
     *
     * <p>Deviation from upstream (as graphiti-net): upstream switches to {@code max_completion_tokens} only for gpt-6
     * models, so JSON-mode calls to the GPT-5 family and o-series fail there with "Unsupported parameter:
     * 'max_tokens'". The port uses {@code max_completion_tokens} for every reasoning model.
     */
    protected static String chatTokenLimitName(String model) {
        return isReasoningModel(model) ? "max_completion_tokens" : "max_tokens";
    }

    // Upstream lets OpenAI's client retry APITimeoutError, APIConnectionError and InternalServerError.
    private static boolean isServerOrConnectionError(Throwable e) {
        if (e instanceof ApiStatusException) {
            int status = ((ApiStatusException) e).getStatusCode();
            return status >= 500 || status == 0;
        }
        return e instanceof ApiConnectionException;
    }

    private static boolean throwIfCache(boolean cache) {
        if (cache) {
            throw new UnsupportedOperationException("Caching is not implemented for OpenAI-based clients");
        }
        return false;
    }
}
