// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/token_tracker.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

/** Token usage accumulated for one prompt. Immutable. */
public final class PromptTokenUsage {
    private final String promptName;
    private final long callCount;
    private final long totalInputTokens;
    private final long totalOutputTokens;

    public PromptTokenUsage(String promptName, long callCount, long totalInputTokens, long totalOutputTokens) {
        this.promptName = promptName;
        this.callCount = callCount;
        this.totalInputTokens = totalInputTokens;
        this.totalOutputTokens = totalOutputTokens;
    }

    public String getPromptName() {
        return promptName;
    }

    public long getCallCount() {
        return callCount;
    }

    public long getTotalInputTokens() {
        return totalInputTokens;
    }

    public long getTotalOutputTokens() {
        return totalOutputTokens;
    }

    /** Input plus output tokens. */
    public long getTotalTokens() {
        return totalInputTokens + totalOutputTokens;
    }

    /** Mean input tokens per call, or 0 if there were no calls. */
    public double getAvgInputTokens() {
        return callCount > 0 ? (double) totalInputTokens / callCount : 0;
    }

    /** Mean output tokens per call, or 0 if there were no calls. */
    public double getAvgOutputTokens() {
        return callCount > 0 ? (double) totalOutputTokens / callCount : 0;
    }

    @Override
    public String toString() {
        return "PromptTokenUsage{promptName=" + promptName + ", callCount=" + callCount + ", totalInputTokens="
                + totalInputTokens + ", totalOutputTokens=" + totalOutputTokens + "}";
    }
}
