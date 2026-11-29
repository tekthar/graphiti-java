// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

/**
 * Settings for an LLM client: API key, model names, base URL, temperature and the output token limit. Immutable;
 * build one with {@link #builder()}.
 */
public final class LLMConfig {
    /** Upstream's {@code DEFAULT_MAX_TOKENS}. */
    public static final int DEFAULT_MAX_TOKENS = 16384;

    /** Upstream's {@code DEFAULT_TEMPERATURE} in {@code config.py}. */
    public static final double DEFAULT_TEMPERATURE = 1;

    private final String apiKey;
    private final String model;
    private final String baseUrl;
    private final Double temperature;
    private final int maxTokens;
    private final String smallModel;

    /** The defaults: no key, no models (each client has its own defaults), temperature 1, 16384 tokens. */
    public LLMConfig() {
        this(builder());
    }

    private LLMConfig(Builder b) {
        this.apiKey = b.apiKey;
        this.model = b.model;
        this.baseUrl = b.baseUrl;
        this.temperature = b.temperature;
        this.maxTokens = b.maxTokens;
        this.smallModel = b.smallModel;
    }

    /** A builder with the defaults. */
    public static Builder builder() {
        return new Builder();
    }

    /** A builder pre-filled with this config's values. */
    public Builder toBuilder() {
        return new Builder().apiKey(apiKey).model(model).baseUrl(baseUrl).temperature(temperature)
                .maxTokens(maxTokens).smallModel(smallModel);
    }

    /** The API key. OpenAI clients fall back to the {@code OPENAI_API_KEY} environment variable. */
    public String getApiKey() {
        return apiKey;
    }

    /** The model for {@link ModelSize#MEDIUM} prompts. Each client has its own default. */
    public String getModel() {
        return model;
    }

    /** The API's base URL. OpenAI clients fall back to {@code OPENAI_BASE_URL}, then to OpenAI. */
    public String getBaseUrl() {
        return baseUrl;
    }

    /** The sampling temperature, or {@code null} to not send one. */
    public Double getTemperature() {
        return temperature;
    }

    /** The maximum number of output tokens. */
    public int getMaxTokens() {
        return maxTokens;
    }

    /** The model for {@link ModelSize#SMALL} prompts. */
    public String getSmallModel() {
        return smallModel;
    }

    /** Prints the settings with the API key redacted, so logging them never logs the key. */
    @Override
    public String toString() {
        return "LLMConfig{apiKey=" + (apiKey == null ? "" : "***") + ", model=" + model + ", baseUrl=" + baseUrl
                + ", temperature=" + temperature + ", maxTokens=" + maxTokens + ", smallModel=" + smallModel + "}";
    }

    /** Builds an {@link LLMConfig}. */
    public static final class Builder {
        private String apiKey;
        private String model;
        private String baseUrl;
        private Double temperature = DEFAULT_TEMPERATURE;
        private int maxTokens = DEFAULT_MAX_TOKENS;
        private String smallModel;

        private Builder() {
        }

        public Builder apiKey(String value) {
            this.apiKey = value;
            return this;
        }

        public Builder model(String value) {
            this.model = value;
            return this;
        }

        public Builder baseUrl(String value) {
            this.baseUrl = value;
            return this;
        }

        /** The sampling temperature; {@code null} means don't send one. */
        public Builder temperature(Double value) {
            this.temperature = value;
            return this;
        }

        public Builder maxTokens(int value) {
            this.maxTokens = value;
            return this;
        }

        public Builder smallModel(String value) {
            this.smallModel = value;
            return this;
        }

        public LLMConfig build() {
            return new LLMConfig(this);
        }
    }
}
