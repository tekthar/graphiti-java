// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Objects;

/** Response of {@code extract_edges.edge}. */
public final class ExtractedEdges {
    @JsonProperty(value = "edges", required = true)
    private List<ExtractedEdge> edges;

    private ExtractedEdges() {
    }

    public ExtractedEdges(List<ExtractedEdge> edges) {
        this.edges = List.copyOf(Objects.requireNonNull(edges, "edges"));
    }

    /** The facts found. */
    public List<ExtractedEdge> getEdges() {
        return edges;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ExtractedEdges)) {
            return false;
        }
        ExtractedEdges other = (ExtractedEdges) o;
        return Objects.equals(edges, other.edges);
    }

    @Override
    public int hashCode() {
        return Objects.hash(edges);
    }

    @Override
    public String toString() {
        return "ExtractedEdges{edges=" + edges + "}";
    }
}
