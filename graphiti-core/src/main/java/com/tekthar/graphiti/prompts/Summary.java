// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/summarize_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** Response of {@code summarize_nodes.summarize_pair} and {@code summarize_context}. */
public final class Summary {
    @JsonProperty(value = "summary", required = true)
    @JsonPropertyDescription("Summary containing the important information about the entity. Under "
            + Snippets.MAX_SUMMARY_CHARS_TEXT + " characters")
    private String text;

    private Summary() {
    }

    public Summary(String text) {
        this.text = Objects.requireNonNull(text, "text");
    }

    /** The summary (upstream field {@code summary}). */
    public String getText() {
        return text;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Summary)) {
            return false;
        }
        Summary other = (Summary) o;
        return Objects.equals(text, other.text);
    }

    @Override
    public int hashCode() {
        return Objects.hash(text);
    }

    @Override
    public String toString() {
        return "Summary{text=" + text + "}";
    }
}
