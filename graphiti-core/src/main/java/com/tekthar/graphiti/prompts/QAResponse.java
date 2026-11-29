// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/eval.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** Response of {@code eval.qa_prompt}. */
public final class QAResponse {
    @JsonProperty(value = "ANSWER", required = true)
    @JsonPropertyDescription("how Alice would answer the question")
    private String answer;

    private QAResponse() {
    }

    public QAResponse(String answer) {
        this.answer = Objects.requireNonNull(answer, "answer");
    }

    /** The answer. */
    public String getAnswer() {
        return answer;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof QAResponse)) {
            return false;
        }
        QAResponse other = (QAResponse) o;
        return Objects.equals(answer, other.answer);
    }

    @Override
    public int hashCode() {
        return Objects.hash(answer);
    }

    @Override
    public String toString() {
        return "QAResponse{answer=" + answer + "}";
    }
}
