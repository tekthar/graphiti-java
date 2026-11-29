// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_nodes_and_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** An entity found by {@code extract_nodes_and_edges.extract_message}. */
@JsonClassDescription("Entity extracted by the combined node+edge extraction prompt.")
public final class CombinedEntity {
    @JsonProperty(value = "name", required = true)
    @JsonPropertyDescription("Name of the extracted entity")
    private String name;

    @JsonProperty(value = "entity_type_id", required = true)
    @JsonPropertyDescription("ID of the classified entity type. Must be one of the provided entity_type_id integers.")
    private int entityTypeId;

    private CombinedEntity() {
    }

    public CombinedEntity(String name, int entityTypeId) {
        this.name = Objects.requireNonNull(name, "name");
        this.entityTypeId = entityTypeId;
    }

    /** The entity's name. */
    public String getName() {
        return name;
    }

    /** The id of the entity type. */
    public int getEntityTypeId() {
        return entityTypeId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CombinedEntity)) {
            return false;
        }
        CombinedEntity other = (CombinedEntity) o;
        return Objects.equals(name, other.name)
                && entityTypeId == other.entityTypeId;
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, entityTypeId);
    }

    @Override
    public String toString() {
        return "CombinedEntity{name=" + name + ", entityTypeId=" + entityTypeId + "}";
    }
}
