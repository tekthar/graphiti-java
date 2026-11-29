// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti_types.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.crossencoder.CrossEncoderClient;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.GenerateOptions;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.llm.ResponseModelSchema;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.prompts.PromptLibrary;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.helpers.NOPLogger;

/**
 * The services one Graphiti call uses: storage, LLM, embedder, cross-encoder and prompts. Upstream's
 * {@code GraphitiClients}; the pipeline functions (the {@code maintenance} package) take it instead of the whole
 * {@code Graphiti} instance. Immutable; build one with {@link #builder()}.
 */
public final class GraphitiClients {
    private final GraphDriver driver;
    private final LLMClient llmClient;
    private final EmbedderClient embedder;
    private final CrossEncoderClient crossEncoder;
    private final PromptLibrary promptLibrary;
    private final Map<String, LLMClient> promptRoutes;
    private final Integer maxCoroutines;
    private final Logger logger;

    private GraphitiClients(Builder b) {
        this.driver = Objects.requireNonNull(b.driver, "driver");
        this.llmClient = Objects.requireNonNull(b.llmClient, "llmClient");
        this.embedder = Objects.requireNonNull(b.embedder, "embedder");
        this.crossEncoder = b.crossEncoder;
        this.promptLibrary = b.promptLibrary == null ? PromptLibrary.DEFAULT : b.promptLibrary;
        this.promptRoutes = b.promptRoutes == null ? null
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.promptRoutes));
        this.maxCoroutines = b.maxCoroutines;
        this.logger = b.logger == null ? NOPLogger.NOP_LOGGER : b.logger;
    }

    /** A new builder. */
    public static Builder builder() {
        return new Builder();
    }

    /** A builder pre-filled with these clients. */
    public Builder toBuilder() {
        return new Builder().driver(driver).llmClient(llmClient).embedder(embedder).crossEncoder(crossEncoder)
                .promptLibrary(promptLibrary).promptRoutes(promptRoutes).maxCoroutines(maxCoroutines).logger(logger);
    }

    /** Storage. */
    public GraphDriver getDriver() {
        return driver;
    }

    /** The default LLM. */
    public LLMClient getLlmClient() {
        return llmClient;
    }

    /** The embedder. */
    public EmbedderClient getEmbedder() {
        return embedder;
    }

    /** The reranker, or {@code null} if cross-encoder reranking is not used. */
    public CrossEncoderClient getCrossEncoder() {
        return crossEncoder;
    }

    /** Prompts, with any per-instance overrides. Defaults to {@link PromptLibrary#DEFAULT}. */
    public PromptLibrary getPromptLibrary() {
        return promptLibrary;
    }

    /**
     * Optional routing of individual prompts (by name, for example {@code dedupe_nodes.nodes}) to other LLM clients,
     * such as a cheaper model for deduplication; or {@code null}. Prompts not listed use {@link #getLlmClient()}.
     */
    public Map<String, LLMClient> getPromptRoutes() {
        return promptRoutes;
    }

    /**
     * The cap on concurrent operations per gather (upstream {@code max_coroutines}); {@code null} uses
     * {@code SEMAPHORE_LIMIT} or 20.
     */
    public Integer getMaxCoroutines() {
        return maxCoroutines;
    }

    /** Where the pipeline functions log (upstream's module loggers). Defaults to no logging. */
    public Logger getLogger() {
        return logger;
    }

    /** The LLM client a prompt runs on. */
    public LLMClient clientFor(String promptName) {
        if (promptRoutes != null) {
            LLMClient routed = promptRoutes.get(promptName);
            if (routed != null) {
                return routed;
            }
        }
        return llmClient;
    }

    /**
     * Builds a prompt from the library and runs it, as upstream's {@code generate_prompt_response} /
     * {@code complete_prompt}. The response model is the prompt's fixed schema unless one is given.
     *
     * @param promptName a name from {@code PromptNames}
     * @param context the prompt context, keyed by upstream's snake_case names
     * @param responseModel the response type; {@code null} uses the prompt's registered model
     * @param modelSize which configured model to use; {@code null} is medium
     * @param groupId the group, passed to the language instruction
     * @param maxTokens output token cap; {@code null} uses the client's
     * @param attributeExtraction whether to add the strict attribute-extraction preamble
     * @param cancellationToken cancels the call
     * @return the parsed JSON response
     */
    @SuppressWarnings("try") // The prompt scope is held for the call, not referenced.
    public JsonNode completePrompt(String promptName, Map<String, Object> context, Class<?> responseModel,
            ModelSize modelSize, String groupId, Integer maxTokens, boolean attributeExtraction,
            CancellationToken cancellationToken) {
        Class<?> resolved = PromptLibrary.resolveResponseModel(promptName, responseModel);
        List<Message> messages = promptLibrary.build(promptName, context).asMessages();
        GenerateOptions options = GenerateOptions.builder()
                .maxTokens(maxTokens)
                .modelSize(modelSize == null ? ModelSize.MEDIUM : modelSize)
                .groupId(groupId)
                .promptName(promptName)
                .attributeExtraction(attributeExtraction)
                .build();
        // graphiti-net addition: the prompt name is visible in GraphitiCallContext.current() during the call, also to
        // LLM clients that override generateResponse.
        try (GraphitiCallContext.Scope promptScope = GraphitiCallContext.beginPrompt(promptName)) {
            return clientFor(promptName).generateResponse(messages, resolved, options,
                    CancellationToken.orNone(cancellationToken));
        }
    }

    /** {@link #completePrompt} with the prompt's own response model, medium model size and no group. */
    public JsonNode completePrompt(String promptName, Map<String, Object> context,
            CancellationToken cancellationToken) {
        return completePrompt(promptName, context, null, null, null, null, false, cancellationToken);
    }

    /**
     * Like {@link #completePrompt}, reading the response into {@code responseModel} (see
     * {@link ResponseModelSchema#readValue}).
     *
     * @throws com.tekthar.graphiti.llm.JsonResponseException the response does not match the model
     */
    public <T> T completePromptAs(String promptName, Map<String, Object> context, Class<T> responseModel,
            ModelSize modelSize, String groupId, Integer maxTokens, boolean attributeExtraction,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(responseModel, "responseModel");
        JsonNode element = completePrompt(promptName, context, responseModel, modelSize, groupId, maxTokens,
                attributeExtraction, cancellationToken);
        return ResponseModelSchema.readValue(element, responseModel);
    }

    /** {@link #completePromptAs} with medium model size, no group and the client's token cap. */
    public <T> T completePromptAs(String promptName, Map<String, Object> context, Class<T> responseModel,
            CancellationToken cancellationToken) {
        return completePromptAs(promptName, context, responseModel, null, null, null, false, cancellationToken);
    }

    /** Builds {@link GraphitiClients}. */
    public static final class Builder {
        private GraphDriver driver;
        private LLMClient llmClient;
        private EmbedderClient embedder;
        private CrossEncoderClient crossEncoder;
        private PromptLibrary promptLibrary;
        private Map<String, LLMClient> promptRoutes;
        private Integer maxCoroutines;
        private Logger logger;

        private Builder() {
        }

        /** Storage (required). */
        public Builder driver(GraphDriver value) {
            this.driver = value;
            return this;
        }

        /** The default LLM (required). */
        public Builder llmClient(LLMClient value) {
            this.llmClient = value;
            return this;
        }

        /** The embedder (required). */
        public Builder embedder(EmbedderClient value) {
            this.embedder = value;
            return this;
        }

        /** The reranker; optional. */
        public Builder crossEncoder(CrossEncoderClient value) {
            this.crossEncoder = value;
            return this;
        }

        /** The prompt library; {@code null} uses {@link PromptLibrary#DEFAULT}. */
        public Builder promptLibrary(PromptLibrary value) {
            this.promptLibrary = value;
            return this;
        }

        /** Per-prompt LLM routing; optional. */
        public Builder promptRoutes(Map<String, LLMClient> value) {
            this.promptRoutes = value;
            return this;
        }

        /** The concurrency cap per gather; {@code null} for the default. */
        public Builder maxCoroutines(Integer value) {
            this.maxCoroutines = value;
            return this;
        }

        /** The pipeline's logger; {@code null} for none. */
        public Builder logger(Logger value) {
            this.logger = value;
            return this;
        }

        /** Builds the clients. */
        public GraphitiClients build() {
            return new GraphitiClients(this);
        }
    }
}
