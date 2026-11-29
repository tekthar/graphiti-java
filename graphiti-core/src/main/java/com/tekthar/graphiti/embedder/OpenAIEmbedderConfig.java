// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/embedder/openai.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.embedder;

import java.util.Objects;

/** Settings for {@link OpenAIEmbedder}. Immutable; build one with {@link #builder()}. */
public final class OpenAIEmbedderConfig extends EmbedderConfig {
    /** Upstream's {@code DEFAULT_EMBEDDING_MODEL}. */
    public static final String DEFAULT_EMBEDDING_MODEL = "text-embedding-3-small";

    private final String embeddingModel;
    private final String apiKey;
    private final String baseUrl;

    /** The defaults: {@link #DEFAULT_EMBEDDING_MODEL}, {@link #DEFAULT_EMBEDDING_DIM} dimensions. */
    public OpenAIEmbedderConfig() {
        this(builder());
    }

    private OpenAIEmbedderConfig(Builder b) {
        super(b.embeddingDim);
        this.embeddingModel = Objects.requireNonNull(b.embeddingModel, "embeddingModel");
        this.apiKey = b.apiKey;
        this.baseUrl = b.baseUrl;
    }

    /** A builder with the defaults. */
    public static Builder builder() {
        return new Builder();
    }

    /** A builder pre-filled with these settings. */
    public Builder toBuilder() {
        return new Builder().embeddingDim(getEmbeddingDim()).embeddingModel(embeddingModel).apiKey(apiKey)
                .baseUrl(baseUrl);
    }

    /** The embedding model. */
    public String getEmbeddingModel() {
        return embeddingModel;
    }

    /** The API key. Falls back to {@code OPENAI_API_KEY}. */
    public String getApiKey() {
        return apiKey;
    }

    /** The API's base URL. Falls back to {@code OPENAI_BASE_URL}, then to OpenAI. */
    public String getBaseUrl() {
        return baseUrl;
    }

    /** Prints the settings with the API key redacted, so logging them never logs the key. */
    @Override
    public String toString() {
        return "OpenAIEmbedderConfig { EmbeddingDim = " + getEmbeddingDim() + ", EmbeddingModel = " + embeddingModel
                + ", ApiKey = " + (apiKey == null ? "" : "***") + ", BaseUrl = " + baseUrl + " }";
    }

    /** Builds an {@link OpenAIEmbedderConfig}. */
    public static final class Builder {
        private int embeddingDim = DEFAULT_EMBEDDING_DIM;
        private String embeddingModel = DEFAULT_EMBEDDING_MODEL;
        private String apiKey;
        private String baseUrl;

        private Builder() {
        }

        /** The number of dimensions embeddings are cut to. */
        public Builder embeddingDim(int value) {
            this.embeddingDim = value;
            return this;
        }

        public Builder embeddingModel(String value) {
            this.embeddingModel = value;
            return this;
        }

        public Builder apiKey(String value) {
            this.apiKey = value;
            return this;
        }

        public Builder baseUrl(String value) {
            this.baseUrl = value;
            return this;
        }

        public OpenAIEmbedderConfig build() {
            return new OpenAIEmbedderConfig(this);
        }
    }
}
