// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_nodes_and_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;
import java.util.Objects;

/** Response of {@code extract_nodes_and_edges.extract_message}. */
@JsonClassDescription("Combined node and edge extraction response.")
public final class CombinedExtraction {
    @JsonProperty(value = "extracted_entities", required = true)
    @JsonPropertyDescription("List of extracted entities")
    private List<CombinedEntity> entities;

    @JsonProperty(value = "edges", required = true)
    @JsonPropertyDescription("List of extracted relationship facts")
    private List<CombinedFact> edges;

    private CombinedExtraction() {
    }

    public CombinedExtraction(List<CombinedEntity> entities, List<CombinedFact> edges) {
        this.entities = List.copyOf(Objects.requireNonNull(entities, "entities"));
        this.edges = List.copyOf(Objects.requireNonNull(edges, "edges"));
    }

    /** The entities found. */
    public List<CombinedEntity> getEntities() {
        return entities;
    }

    /** The facts found. */
    public List<CombinedFact> getEdges() {
        return edges;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CombinedExtraction)) {
            return false;
        }
        CombinedExtraction other = (CombinedExtraction) o;
        return Objects.equals(entities, other.entities)
                && Objects.equals(edges, other.edges);
    }

    @Override
    public int hashCode() {
        return Objects.hash(entities, edges);
    }

    @Override
    public String toString() {
        return "CombinedExtraction{entities=" + entities + ", edges=" + edges + "}";
    }
}
