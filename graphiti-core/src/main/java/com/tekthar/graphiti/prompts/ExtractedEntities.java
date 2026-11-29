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

/** Response of {@code extract_nodes.extract_message}, {@code extract_json} and {@code extract_text}. */
public final class ExtractedEntities {
    @JsonProperty(value = "extracted_entities", required = true)
    @JsonPropertyDescription("List of extracted entities")
    private List<ExtractedEntity> entities;

    private ExtractedEntities() {
    }

    public ExtractedEntities(List<ExtractedEntity> entities) {
        this.entities = List.copyOf(Objects.requireNonNull(entities, "entities"));
    }

    /** The entities found. */
    public List<ExtractedEntity> getEntities() {
        return entities;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ExtractedEntities)) {
            return false;
        }
        ExtractedEntities other = (ExtractedEntities) o;
        return Objects.equals(entities, other.entities);
    }

    @Override
    public int hashCode() {
        return Objects.hash(entities);
    }

    @Override
    public String toString() {
        return "ExtractedEntities{entities=" + entities + "}";
    }
}
