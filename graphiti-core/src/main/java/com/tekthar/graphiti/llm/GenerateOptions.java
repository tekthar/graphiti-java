// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from the optional parameters of LLMClient.generate_response in graphiti_core/llm_client/client.py
// (Graphiti v0.31.2), by way of graphiti-net. A graphiti-java addition: Java has no optional parameters.

package com.tekthar.graphiti.llm;

import java.util.Objects;

/**
 * The optional settings of one {@link LLMClient#generateResponse} call. Immutable; {@link #DEFAULT} has none set.
 * Build one with {@link #builder()}, or start from {@link #forPrompt(String)}.
 */
public final class GenerateOptions {
    /** No settings: the client's token limit, the medium model, no group, no prompt name. */
    public static final GenerateOptions DEFAULT = builder().build();

    private final Integer maxTokens;
    private final ModelSize modelSize;
    private final String groupId;
    private final String promptName;
    private final boolean attributeExtraction;
    private final String model;

    private GenerateOptions(Builder b) {
        this.maxTokens = b.maxTokens;
        this.modelSize = Objects.requireNonNull(b.modelSize, "modelSize");
        this.groupId = b.groupId;
        this.promptName = b.promptName;
        this.attributeExtraction = b.attributeExtraction;
        this.model = b.model;
    }

    /** A builder with nothing set. */
    public static Builder builder() {
        return new Builder();
    }

    /** Options naming the prompt, with nothing else set. */
    public static GenerateOptions forPrompt(String promptName) {
        return builder().promptName(promptName).build();
    }

    /** A builder pre-filled with these options. */
    public Builder toBuilder() {
        return new Builder().maxTokens(maxTokens).modelSize(modelSize).groupId(groupId).promptName(promptName)
                .attributeExtraction(attributeExtraction).model(model);
    }

    /** The output token limit; {@code null} means the client's {@link LLMClient#getMaxTokens()}. */
    public Integer getMaxTokens() {
        return maxTokens;
    }

    /** Which configured model to use. Defaults to {@link ModelSize#MEDIUM}. */
    public ModelSize getModelSize() {
        return modelSize;
    }

    /** The graph partition, passed to {@link LLMClient#getExtractionLanguageInstruction(String)}. */
    public String getGroupId() {
        return groupId;
    }

    /** The prompt's name, used for tracing, token tracking and the model-call gate. */
    public String getPromptName() {
        return promptName;
    }

    /** Whether to add the strict attribute-extraction framing to the system message. */
    public boolean isAttributeExtraction() {
        return attributeExtraction;
    }

    /** A model that overrides {@link #getModelSize()} for this call, or {@code null}. */
    public String getModel() {
        return model;
    }

    @Override
    public String toString() {
        return "GenerateOptions{maxTokens=" + maxTokens + ", modelSize=" + modelSize + ", groupId=" + groupId
                + ", promptName=" + promptName + ", attributeExtraction=" + attributeExtraction + ", model=" + model
                + "}";
    }

    /** Builds {@link GenerateOptions}. */
    public static final class Builder {
        private Integer maxTokens;
        private ModelSize modelSize = ModelSize.MEDIUM;
        private String groupId;
        private String promptName;
        private boolean attributeExtraction;
        private String model;

        private Builder() {
        }

        public Builder maxTokens(Integer value) {
            this.maxTokens = value;
            return this;
        }

        public Builder modelSize(ModelSize value) {
            this.modelSize = value;
            return this;
        }

        public Builder groupId(String value) {
            this.groupId = value;
            return this;
        }

        public Builder promptName(String value) {
            this.promptName = value;
            return this;
        }

        public Builder attributeExtraction(boolean value) {
            this.attributeExtraction = value;
            return this;
        }

        public Builder model(String value) {
            this.model = value;
            return this;
        }

        public GenerateOptions build() {
            return new GenerateOptions(this);
        }
    }
}
