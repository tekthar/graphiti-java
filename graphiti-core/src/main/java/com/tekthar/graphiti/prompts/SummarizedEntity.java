// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** An updated summary for one entity, in a batch. */
public final class SummarizedEntity {
    @JsonProperty(value = "name", required = true)
    @JsonPropertyDescription("Name of the entity being summarized")
    private String name;

    @JsonProperty(value = "summary", required = true)
    @JsonPropertyDescription("Updated summary for the entity")
    private String summary;

    private SummarizedEntity() {
    }

    public SummarizedEntity(String name, String summary) {
        this.name = Objects.requireNonNull(name, "name");
        this.summary = Objects.requireNonNull(summary, "summary");
    }

    /** The name of the entity summarized. */
    public String getName() {
        return name;
    }

    /** The updated summary. */
    public String getSummary() {
        return summary;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SummarizedEntity)) {
            return false;
        }
        SummarizedEntity other = (SummarizedEntity) o;
        return Objects.equals(name, other.name)
                && Objects.equals(summary, other.summary);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, summary);
    }

    @Override
    public String toString() {
        return "SummarizedEntity{name=" + name + ", summary=" + summary + "}";
    }
}
