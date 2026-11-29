// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** A summary of one entity. */
public final class EntitySummary {
    @JsonProperty(value = "summary", required = true)
    @JsonPropertyDescription("Summary of the entity")
    private String summary;

    private EntitySummary() {
    }

    public EntitySummary(String summary) {
        this.summary = Objects.requireNonNull(summary, "summary");
    }

    /** The summary. */
    public String getSummary() {
        return summary;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof EntitySummary)) {
            return false;
        }
        EntitySummary other = (EntitySummary) o;
        return Objects.equals(summary, other.summary);
    }

    @Override
    public int hashCode() {
        return Objects.hash(summary);
    }

    @Override
    public String toString() {
        return "EntitySummary{summary=" + summary + "}";
    }
}
