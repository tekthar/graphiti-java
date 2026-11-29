// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;
import java.util.Objects;

/** Response of {@code extract_edges.extract_timestamps_batch}. */
@JsonClassDescription("Temporal bounds for a batch of facts.")
public final class BatchEdgeTimestamps {
    @JsonProperty(value = "timestamps", required = true)
    @JsonPropertyDescription("Timestamps for each fact, in the same order as the input facts")
    private List<EdgeTimestamps> timestamps;

    private BatchEdgeTimestamps() {
    }

    public BatchEdgeTimestamps(List<EdgeTimestamps> timestamps) {
        this.timestamps = List.copyOf(Objects.requireNonNull(timestamps, "timestamps"));
    }

    /** The bounds, in the order of the input facts. */
    public List<EdgeTimestamps> getTimestamps() {
        return timestamps;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof BatchEdgeTimestamps)) {
            return false;
        }
        BatchEdgeTimestamps other = (BatchEdgeTimestamps) o;
        return Objects.equals(timestamps, other.timestamps);
    }

    @Override
    public int hashCode() {
        return Objects.hash(timestamps);
    }

    @Override
    public String toString() {
        return "BatchEdgeTimestamps{timestamps=" + timestamps + "}";
    }
}
