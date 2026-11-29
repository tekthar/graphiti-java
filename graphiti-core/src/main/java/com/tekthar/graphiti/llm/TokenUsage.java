// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/token_tracker.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

/** Token usage for one LLM call, or a total. */
public final class TokenUsage {
    private final long inputTokens;
    private final long outputTokens;

    public TokenUsage(long inputTokens, long outputTokens) {
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
    }

    public long getInputTokens() {
        return inputTokens;
    }

    public long getOutputTokens() {
        return outputTokens;
    }

    /** Input plus output tokens. */
    public long getTotalTokens() {
        return inputTokens + outputTokens;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TokenUsage && ((TokenUsage) o).inputTokens == inputTokens
                && ((TokenUsage) o).outputTokens == outputTokens;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(inputTokens) * 31 + Long.hashCode(outputTokens);
    }

    @Override
    public String toString() {
        return "TokenUsage{inputTokens=" + inputTokens + ", outputTokens=" + outputTokens + "}";
    }
}
