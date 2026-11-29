// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallKind;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.telemetry.GraphitiTelemetry;
import com.tekthar.graphiti.telemetry.Span;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base class for LLM clients. It prepares the messages (attribute-extraction framing, the response schema, the
 * language instruction, input cleaning), retries transient failures, traces each call, asks the model-call gate,
 * records token usage and, optionally, caches responses. Subclasses implement {@link #generateResponseCore}.
 *
 * <p>Calls block the calling thread; implementations are thread-safe. A prompt is usually run as
 *
 * <pre>{@code
 * List<Message> messages = PromptLibrary.DEFAULT.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, context).asMessages();
 * ExtractedEntities result = llm.generateResponseAs(messages, ExtractedEntities.class,
 *         GenerateOptions.builder().promptName(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE).groupId(groupId).build(),
 *         cancellationToken);
 * }</pre>
 */
public abstract class LLMClient {
    /** Upstream's {@code DEFAULT_CACHE_DIR}. */
    public static final String DEFAULT_CACHE_DIR = "./llm_cache";

    /** Attempts made by {@link #generateResponseWithRetry}, including the first. */
    public static final int RETRY_ATTEMPTS = 4;

    static final String ATTRIBUTE_EXTRACTION_SENTINEL = "<<graphiti.attr_extraction.preamble.v1>>";

    private static final String ZERO_WIDTH_CHARACTERS = "\u200b\u200c\u200d\ufeff\u2060";

    private static final Pattern OPENING_FENCE = Pattern.compile("^```[a-zA-Z0-9_-]*[ \\t]*\\r?\\n?");
    private static final Pattern CLOSING_FENCE = Pattern.compile("\\r?\\n?```[ \\t]*$");

    private static final ObjectMapper PARSER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** Waits between retries; tests replace it so they don't sleep. */
    @FunctionalInterface
    interface RetrySleeper {
        void sleep(Duration delay, CancellationToken cancellationToken);
    }

    private final LLMConfig config;
    private final boolean cacheEnabled;
    private final TokenUsageTracker tokenTracker = new TokenUsageTracker();
    private String model;
    private String smallModel;
    private Double temperature;
    private int maxTokens;
    private LLMCache cache;
    private volatile Logger logger = LoggerFactory.getLogger(getClass());
    private volatile RetrySleeper retrySleeper = LLMClient::sleep;

    /**
     * Creates the client.
     *
     * @param config the settings; {@code null} means defaults
     * @param cache whether to cache responses on disk in {@link #DEFAULT_CACHE_DIR}. Off by default.
     */
    protected LLMClient(LLMConfig config, boolean cache) {
        this(config, cache, null);
    }

    /**
     * Creates the client with a default output token limit that overrides the config's, as the OpenAI clients take.
     *
     * @param config the settings; {@code null} means defaults
     * @param cache whether to cache responses on disk in {@link #DEFAULT_CACHE_DIR}
     * @param maxTokens the default output token limit, or {@code null} for {@link LLMConfig#getMaxTokens()}
     */
    protected LLMClient(LLMConfig config, boolean cache, Integer maxTokens) {
        this.config = config != null ? config : new LLMConfig();
        this.model = this.config.getModel();
        this.smallModel = this.config.getSmallModel();
        this.temperature = this.config.getTemperature();
        this.maxTokens = maxTokens != null ? maxTokens : this.config.getMaxTokens();
        this.cacheEnabled = cache;
        if (cache) {
            this.cache = new LLMCache(DEFAULT_CACHE_DIR);
        }
    }

    /** Creates the client without caching. */
    protected LLMClient(LLMConfig config) {
        this(config, false);
    }

    /**
     * Creates the client with caching on, in a cache of the caller's choosing.
     *
     * @param config the settings; {@code null} means defaults
     * @param cache the response cache
     */
    protected LLMClient(LLMConfig config, LLMCache cache) {
        this.config = config != null ? config : new LLMConfig();
        this.model = this.config.getModel();
        this.smallModel = this.config.getSmallModel();
        this.temperature = this.config.getTemperature();
        this.maxTokens = this.config.getMaxTokens();
        this.cacheEnabled = true;
        this.cache = Objects.requireNonNull(cache, "cache");
    }

    /** The settings the client was created with. */
    public final LLMConfig getConfig() {
        return config;
    }

    /** The model for {@link ModelSize#MEDIUM} prompts. */
    public final String getModel() {
        return model;
    }

    protected final void setModel(String model) {
        this.model = model;
    }

    /** The model for {@link ModelSize#SMALL} prompts. */
    public final String getSmallModel() {
        return smallModel;
    }

    protected final void setSmallModel(String smallModel) {
        this.smallModel = smallModel;
    }

    /** The sampling temperature, or {@code null} to not send one. */
    public final Double getTemperature() {
        return temperature;
    }

    protected final void setTemperature(Double temperature) {
        this.temperature = temperature;
    }

    /** The default maximum number of output tokens. */
    public final int getMaxTokens() {
        return maxTokens;
    }

    protected final void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    /** Whether responses are cached. */
    public final boolean isCacheEnabled() {
        return cacheEnabled;
    }

    /** The response cache, or {@code null} when caching is off. Upstream: {@code cache_dir}. */
    public final LLMCache getCache() {
        return cache;
    }

    /** Token usage per prompt name. Upstream: {@code token_tracker}. */
    public final TokenUsageTracker getTokenTracker() {
        return tokenTracker;
    }

    /** Where the client logs retries and failures. */
    public final Logger getLogger() {
        return logger;
    }

    public final void setLogger(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    void setRetrySleeper(RetrySleeper retrySleeper) {
        this.retrySleeper = Objects.requireNonNull(retrySleeper, "retrySleeper");
    }

    /** The default language instruction appended to the first message (upstream's
     * {@code get_extraction_language_instruction}). */
    public static String defaultExtractionLanguageInstruction() {
        return defaultExtractionLanguageInstruction(null);
    }

    /**
     * The default language instruction appended to the first message. Upstream's
     * {@code get_extraction_language_instruction}; override {@link #getExtractionLanguageInstruction} to change it,
     * for example per group.
     */
    public static String defaultExtractionLanguageInstruction(String groupId) {
        return "\n\nAny extracted information should be returned in the same language as it was written in. "
                + "Only output non-English text when the user has written full sentences or phrases in that non-English "
                + "language. Otherwise, output English.";
    }

    /** {@link #generateResponse(List, Class, GenerateOptions, CancellationToken)} with no response model or options. */
    public final JsonNode generateResponse(List<Message> messages) {
        return generateResponse(messages, null, GenerateOptions.DEFAULT, CancellationToken.NONE);
    }

    /** {@link #generateResponse(List, Class, GenerateOptions, CancellationToken)} with no options. */
    public final JsonNode generateResponse(List<Message> messages, Class<?> responseModel) {
        return generateResponse(messages, responseModel, GenerateOptions.DEFAULT, CancellationToken.NONE);
    }

    /** {@link #generateResponse(List, Class, GenerateOptions, CancellationToken)} without cancellation. */
    public final JsonNode generateResponse(List<Message> messages, Class<?> responseModel, GenerateOptions options) {
        return generateResponse(messages, responseModel, options, CancellationToken.NONE);
    }

    /**
     * Sends {@code messages} to the LLM and returns its JSON response, parsed. Blocks until the response arrives.
     *
     * <p>The client appends instructions to the messages in place, as upstream does, so {@code messages} must be
     * mutable messages in a mutable list (as {@link com.tekthar.graphiti.prompts.ChatPrompt#asMessages()} returns).
     *
     * @param messages the prompt; usually a system message followed by a user message
     * @param responseModel the type the response must match, whose JSON schema is sent to the LLM; or {@code null}
     * @param options the token limit, model size, group, prompt name, attribute-extraction framing and model
     * @param cancellationToken cancels the call
     * @return the parsed JSON response
     * @throws com.tekthar.graphiti.ModelCallRefusedException the operation's model-call gate refused the call
     * @throws CancellationException the token was cancelled
     */
    @SuppressWarnings("try") // The prompt scope is held for the call, not referenced.
    public JsonNode generateResponse(List<Message> messages, Class<?> responseModel, GenerateOptions options,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(messages, "messages");
        GenerateOptions opts = options != null ? options : GenerateOptions.DEFAULT;
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        int resolvedMaxTokens = opts.getMaxTokens() != null ? opts.getMaxTokens() : maxTokens;
        String promptName = opts.getPromptName();

        // The strict attribute-extraction framing belongs on the system message so it reaches every provider
        // regardless of structured-output mechanism.
        applyAttributeExtractionPreamble(messages, opts.isAttributeExtraction());

        if (responseModel != null) {
            appendResponseSchema(messages, responseModel);
        }

        Message first = messages.get(0);
        first.setContent(first.getContent() + getExtractionLanguageInstruction(opts.getGroupId()));

        for (Message message : messages) {
            message.setContent(cleanInput(message.getContent()));
        }

        // graphiti-net addition: hosts see the prompt in the ambient call context.
        try (GraphitiCallContext.Scope promptScope = GraphitiCallContext.beginPrompt(promptName);
                Span span = startGenerateSpan(opts.getModelSize(), resolvedMaxTokens, promptName)) {
            span.setAttribute("cache.enabled", cacheEnabled);

            String cacheKey = null;
            if (cacheEnabled && cache != null) {
                cacheKey = getCacheKey(messages, opts.getModel());
                JsonNode cached = cache.get(cacheKey);
                if (cached != null) {
                    ProviderLog.cacheHit(logger, cacheKey);
                    span.setAttribute("cache.hit", true);
                    return cached;
                }
            }
            span.setAttribute("cache.hit", false);

            // graphiti-net addition: the operation's model call gate may refuse the call (ModelCallRefusedException).
            GraphitiCallContext.ensureAllowed(ModelCallKind.LLM, promptName, token);

            LLMClientResponse response;
            try {
                response = generateResponseWithRetry(messages, responseModel, resolvedMaxTokens, opts.getModelSize(),
                        opts.getModel(), token);
            } catch (RuntimeException e) {
                GraphitiTelemetry.recordError(span, e);
                throw e;
            }

            recordUsage(promptName, response);

            if (cacheKey != null) {
                cache.set(cacheKey, response.getResponse());
            }
            span.setOk();
            return response.getResponse();
        }
    }

    /** {@link #generateResponseAs(List, Class, GenerateOptions, CancellationToken)} with no options. */
    public final <T> T generateResponseAs(List<Message> messages, Class<T> responseModel) {
        return generateResponseAs(messages, responseModel, GenerateOptions.DEFAULT, CancellationToken.NONE);
    }

    /** {@link #generateResponseAs(List, Class, GenerateOptions, CancellationToken)} without cancellation. */
    public final <T> T generateResponseAs(List<Message> messages, Class<T> responseModel, GenerateOptions options) {
        return generateResponseAs(messages, responseModel, options, CancellationToken.NONE);
    }

    /**
     * Sends {@code messages} to the LLM with {@code responseModel} as the response model, and reads the response into
     * a {@code T} (see {@link ResponseModelSchema#readValue}).
     *
     * @throws JsonResponseException the response doesn't match {@code T}
     */
    public final <T> T generateResponseAs(List<Message> messages, Class<T> responseModel, GenerateOptions options,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(responseModel, "responseModel");
        JsonNode node = generateResponse(messages, responseModel, options, cancellationToken);
        return ResponseModelSchema.readValue(node, responseModel);
    }

    /**
     * The instruction about output language appended to the first message.
     *
     * @param groupId the graph partition, so the instruction can differ per group
     * @return the instruction, or an empty string for none
     */
    protected String getExtractionLanguageInstruction(String groupId) {
        return defaultExtractionLanguageInstruction(groupId);
    }

    /** Calls the provider once. Implementations parse the response and report token usage. */
    protected abstract LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel,
            int maxTokens, ModelSize modelSize, String model, CancellationToken cancellationToken);

    /**
     * Calls {@link #generateResponseCore}, retrying rate limits, empty responses, malformed JSON and server errors up
     * to {@link #RETRY_ATTEMPTS} attempts with random exponential backoff (5 to 120 seconds), as upstream's tenacity
     * policy does.
     */
    protected LLMClientResponse generateResponseWithRetry(List<Message> messages, Class<?> responseModel,
            int maxTokens, ModelSize modelSize, String model, CancellationToken cancellationToken) {
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        for (int attempt = 1; ; attempt++) {
            try {
                return generateResponseCore(messages, responseModel, maxTokens, modelSize, model, token);
            } catch (RuntimeException e) {
                if (attempt >= RETRY_ATTEMPTS || !isServerOrRetryError(e) || token.isCancellationRequested()) {
                    throw e;
                }
                Duration delay = retryDelay(attempt);
                ProviderLog.retrying(logger, e, "generateResponseCore", attempt);
                retrySleeper.sleep(delay, token);
            }
        }
    }

    /** Records a call's tokens in the client's tracker and in the running operation's usage. */
    protected void recordUsage(String promptName, LLMClientResponse response) {
        tokenTracker.record(promptName, response.getInputTokens(), response.getOutputTokens());
        GraphitiCallContext context = GraphitiCallContext.current();
        if (context != null) {
            context.getUsage().record(promptName, response.getInputTokens(), response.getOutputTokens());
        }
    }

    /**
     * Whether an error is worth retrying: rate limits, empty responses, malformed JSON, and HTTP 5xx errors.
     * Upstream: {@code is_server_or_retry_error}.
     */
    public static boolean isServerOrRetryError(Throwable exception) {
        if (exception instanceof RateLimitException || exception instanceof EmptyResponseException
                || exception instanceof JsonResponseException) {
            return true;
        }
        if (exception instanceof ApiStatusException) {
            int status = ((ApiStatusException) exception).getStatusCode();
            return status >= 500 && status < 600;
        }
        return false;
    }

    /** Whether an exception from a provider means the rate limit was hit (HTTP 429). */
    protected static boolean isRateLimit(Throwable exception) {
        return exception instanceof ApiStatusException && ((ApiStatusException) exception).getStatusCode() == 429;
    }

    /**
     * Removes text that breaks LLM APIs: unpaired surrogates (invalid Unicode), zero-width characters and control
     * characters other than newline, carriage return and tab.
     */
    public static String cleanInput(String input) {
        Objects.requireNonNull(input, "input");
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < input.length() && Character.isLowSurrogate(input.charAt(i + 1))) {
                    sb.append(c).append(input.charAt(i + 1));
                    i++;
                }
                continue;
            }
            if (Character.isLowSurrogate(c) || ZERO_WIDTH_CHARACTERS.indexOf(c) >= 0) {
                continue;
            }
            if (c >= 32 || c == '\n' || c == '\r' || c == '\t') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * For attribute-extraction calls, adds an instruction to the system message that field descriptions in the schema
     * describe values and must never be copied into them. Changes {@code messages} in place, and does nothing if the
     * instruction is already there.
     */
    public static void applyAttributeExtractionPreamble(List<Message> messages, boolean attributeExtraction) {
        Objects.requireNonNull(messages, "messages");
        if (!attributeExtraction || messages.isEmpty()) {
            return;
        }
        String note = "\n\n" + ATTRIBUTE_EXTRACTION_SENTINEL + "\n"
                + "ATTRIBUTE EXTRACTION: Field descriptions in the response schema describe "
                + "what a real value LOOKS LIKE — they are NEVER themselves valid values and "
                + "must NEVER be copied into any field. If you have no value for a field, set "
                + "it to null; never explain the absence in the field itself.";
        Message target = messages.get(0);
        if (target.getContent().contains(ATTRIBUTE_EXTRACTION_SENTINEL)) {
            return;
        }
        if ("system".equals(target.getRole())) {
            target.setContent(target.getContent() + note);
        } else {
            target.setContent(note.strip() + "\n\n" + target.getContent());
        }
    }

    /** Appends the response model's JSON schema to the last message, as upstream's prompt does. */
    protected static void appendResponseSchema(List<Message> messages, Class<?> responseModel) {
        Objects.requireNonNull(messages, "messages");
        String serialized = ResponseModelSchema.serialize(responseModel);
        Message last = messages.get(messages.size() - 1);
        last.setContent(last.getContent() + "\n\nRespond with a JSON object in the following format:\n\n" + serialized);
    }

    /**
     * The cache key for a request: the MD5 of the model name and the messages, written as upstream does so the keys
     * match.
     */
    protected String getCacheKey(List<Message> messages, String model) {
        Objects.requireNonNull(messages, "messages");
        ArrayNode list = JsonNodeFactory.instance.arrayNode();
        for (Message m : messages) {
            ObjectNode item = list.addObject();
            item.put("role", m.getRole());
            item.put("content", m.getContent());
        }
        String resolved = model != null ? model : (this.model != null ? this.model : "None");
        String keyString = resolved + ":" + PythonJson.dumps(list, true);
        try {
            byte[] hash = MessageDigest.getInstance("MD5").digest(keyString.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 is not available", e);
        }
    }

    /** The provider name used in traces. The default guesses it from the class name. */
    protected String getProviderType() {
        String name = getClass().getSimpleName().toLowerCase(Locale.ROOT);
        if (name.contains("openai")) {
            return "openai";
        }
        if (name.contains("anthropic")) {
            return "anthropic";
        }
        if (name.contains("gemini")) {
            return "gemini";
        }
        if (name.contains("groq")) {
            return "groq";
        }
        return "unknown";
    }

    /**
     * Describes a failed generation for logs: message count, roles and the first 500 characters of the output, but not
     * the messages themselves, which may contain personal data.
     */
    protected static String getFailedGenerationLog(List<Message> messages, String output) {
        Objects.requireNonNull(messages, "messages");
        StringBuilder log = new StringBuilder();
        log.append("Input messages: ").append(messages.size()).append(" message(s), ");
        log.append("roles: [").append(messages.stream().map(m -> "'" + m.getRole() + "'")
                .collect(Collectors.joining(", "))).append("]\n");
        if (output != null) {
            String truncated = output.length() > 500 ? output.substring(0, 500) + "..." : output;
            log.append("Raw output (truncated): ").append(truncated).append('\n');
        } else {
            log.append("No raw output available");
        }
        return log.toString();
    }

    /** Starts the {@code llm.generate} span with the standard attributes. Never returns {@code null}. */
    protected Span startGenerateSpan(ModelSize modelSize, int maxTokens, String promptName) {
        Span span = GraphitiTelemetry.startSpan("llm.generate");
        if (span.isRecording()) {
            span.setAttribute("llm.provider", getProviderType());
            span.setAttribute("model.size", modelSize == ModelSize.SMALL ? "small" : "medium");
            span.setAttribute("max_tokens", maxTokens);
            if (promptName != null && !promptName.isEmpty()) {
                span.setAttribute("prompt.name", promptName);
            }
        }
        return span;
    }

    /**
     * Parses a JSON response body.
     *
     * @throws JsonResponseException the text is not a single JSON value
     */
    protected static JsonNode parseJson(String text) {
        try {
            JsonNode node = PARSER.readTree(text);
            if (node == null || node.isMissingNode()) {
                throw new JsonResponseException("The response is empty, not JSON.");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw new JsonResponseException("The response is not valid JSON: " + e.getOriginalMessage(), e);
        }
    }

    /**
     * Strips a Markdown code fence around a JSON payload. Models served through Ollama, llama.cpp and similar often
     * wrap JSON in a {@code ```json} fence even when a JSON response format is requested. From upstream's
     * {@code OpenAIGenericClient._strip_code_fences}.
     */
    public static String stripCodeFences(String text) {
        Objects.requireNonNull(text, "text");
        String stripped = text.strip();
        if (stripped.startsWith("```")) {
            stripped = OPENING_FENCE.matcher(stripped).replaceFirst("");
            stripped = CLOSING_FENCE.matcher(stripped).replaceFirst("");
        }
        return stripped.strip();
    }

    /** tenacity's {@code wait_random_exponential(multiplier=10, min=5, max=120)}: uniform(min, clamp(10 * 2^(n-1))). */
    static Duration retryDelay(int attempt) {
        double high = Math.min(Math.max(10 * Math.pow(2, attempt - 1), 5), 120);
        double seconds = 5 + ThreadLocalRandom.current().nextDouble() * (high - 5);
        return Duration.ofNanos((long) (seconds * 1_000_000_000L));
    }

    /** Sleeps for {@code delay}, waking early and throwing {@link CancellationException} if the token fires. */
    static void sleep(Duration delay, CancellationToken cancellationToken) {
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        token.throwIfCancellationRequested();
        CountDownLatch latch = new CountDownLatch(1);
        if (token != CancellationToken.NONE) {
            token.onCancel(latch::countDown);
        }
        try {
            latch.await(delay.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            CancellationException cancelled = new CancellationException("The operation was interrupted.");
            cancelled.initCause(e);
            throw cancelled;
        }
        token.throwIfCancellationRequested();
    }
}
