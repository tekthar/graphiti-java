// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/dedupe_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;
import java.util.Objects;

/** Response of {@code dedupe_nodes.node} and {@code dedupe_nodes.nodes}. */
public final class NodeResolutions {
    @JsonProperty(value = "entity_resolutions", required = true)
    @JsonPropertyDescription("List of resolved nodes")
    private List<NodeDuplicate> entityResolutions;

    private NodeResolutions() {
    }

    public NodeResolutions(List<NodeDuplicate> entityResolutions) {
        this.entityResolutions = List.copyOf(Objects.requireNonNull(entityResolutions, "entityResolutions"));
    }

    /** The resolutions. */
    public List<NodeDuplicate> getEntityResolutions() {
        return entityResolutions;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof NodeResolutions)) {
            return false;
        }
        NodeResolutions other = (NodeResolutions) o;
        return Objects.equals(entityResolutions, other.entityResolutions);
    }

    @Override
    public int hashCode() {
        return Objects.hash(entityResolutions);
    }

    @Override
    public String toString() {
        return "NodeResolutions{entityResolutions=" + entityResolutions + "}";
    }
}
