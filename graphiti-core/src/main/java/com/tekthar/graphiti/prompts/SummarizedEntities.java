// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;
import java.util.Objects;

/** Response of {@code extract_nodes.extract_summaries_batch} and {@code extract_nodes.extract_entity_summaries_from_episodes}. */
public final class SummarizedEntities {
    @JsonProperty(value = "summaries", required = true)
    @JsonPropertyDescription("List of entity summaries. Only include entities that need summary updates.")
    private List<SummarizedEntity> summaries;

    private SummarizedEntities() {
    }

    public SummarizedEntities(List<SummarizedEntity> summaries) {
        this.summaries = List.copyOf(Objects.requireNonNull(summaries, "summaries"));
    }

    /** The updated summaries; only entities that need one. */
    public List<SummarizedEntity> getSummaries() {
        return summaries;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SummarizedEntities)) {
            return false;
        }
        SummarizedEntities other = (SummarizedEntities) o;
        return Objects.equals(summaries, other.summaries);
    }

    @Override
    public int hashCode() {
        return Objects.hash(summaries);
    }

    @Override
    public String toString() {
        return "SummarizedEntities{summaries=" + summaries + "}";
    }
}
