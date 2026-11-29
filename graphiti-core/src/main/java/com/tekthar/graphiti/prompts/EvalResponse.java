// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/eval.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** Response of {@code eval.eval_prompt}. */
public final class EvalResponse {
    @JsonProperty(value = "is_correct", required = true)
    @JsonPropertyDescription("boolean if the answer is correct or incorrect")
    private boolean isCorrect;

    @JsonProperty(value = "reasoning", required = true)
    @JsonPropertyDescription("why you determined the response was correct or incorrect")
    private String reasoning;

    private EvalResponse() {
    }

    public EvalResponse(boolean isCorrect, String reasoning) {
        this.isCorrect = isCorrect;
        this.reasoning = Objects.requireNonNull(reasoning, "reasoning");
    }

    /** Whether the answer is correct. */
    public boolean isCorrect() {
        return isCorrect;
    }

    /** Why. */
    public String getReasoning() {
        return reasoning;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof EvalResponse)) {
            return false;
        }
        EvalResponse other = (EvalResponse) o;
        return isCorrect == other.isCorrect
                && Objects.equals(reasoning, other.reasoning);
    }

    @Override
    public int hashCode() {
        return Objects.hash(isCorrect, reasoning);
    }

    @Override
    public String toString() {
        return "EvalResponse{isCorrect=" + isCorrect + ", reasoning=" + reasoning + "}";
    }
}
