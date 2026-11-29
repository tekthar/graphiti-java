// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/summarize_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** Response of {@code summarize_nodes.summary_description}. */
public final class SummaryDescription {
    @JsonProperty(value = "description", required = true)
    @JsonPropertyDescription("One sentence description of the provided summary")
    private String description;

    private SummaryDescription() {
    }

    public SummaryDescription(String description) {
        this.description = Objects.requireNonNull(description, "description");
    }

    /** The one-sentence description. */
    public String getDescription() {
        return description;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SummaryDescription)) {
            return false;
        }
        SummaryDescription other = (SummaryDescription) o;
        return Objects.equals(description, other.description);
    }

    @Override
    public int hashCode() {
        return Objects.hash(description);
    }

    @Override
    public String toString() {
        return "SummaryDescription{description=" + description + "}";
    }
}
