// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/summarize_sagas.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** Response of {@code summarize_sagas.summarize_saga}. */
public final class SagaSummary {
    @JsonProperty(value = "summary", required = true)
    @JsonPropertyDescription("Factual knowledge brief. Under " + Snippets.MAX_SUMMARY_CHARS_TEXT + " characters.")
    private String summary;

    private SagaSummary() {
    }

    public SagaSummary(String summary) {
        this.summary = Objects.requireNonNull(summary, "summary");
    }

    /** The knowledge brief. */
    public String getSummary() {
        return summary;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SagaSummary)) {
            return false;
        }
        SagaSummary other = (SagaSummary) o;
        return Objects.equals(summary, other.summary);
    }

    @Override
    public int hashCode() {
        return Objects.hash(summary);
    }

    @Override
    public String toString() {
        return "SagaSummary{summary=" + summary + "}";
    }
}
