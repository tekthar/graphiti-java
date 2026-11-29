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

/** An entity found by the entity extraction prompts. */
public final class ExtractedEntity {
    @JsonProperty(value = "name", required = true)
    @JsonPropertyDescription("Name of the extracted entity")
    private String name;

    @JsonProperty(value = "entity_type_id", required = true)
    @JsonPropertyDescription("ID of the classified entity type. Must be one of the provided entity_type_id integers.")
    private int entityTypeId;

    @JsonProperty("episode_indices")
    @JsonPropertyDescription("List of episode numbers (0-indexed) this entity was extracted from. When processing a single episode, this should be [0].")
    private List<Integer> episodeIndices = List.of(0);

    private ExtractedEntity() {
    }

    public ExtractedEntity(String name, int entityTypeId, List<Integer> episodeIndices) {
        this.name = Objects.requireNonNull(name, "name");
        this.entityTypeId = entityTypeId;
        this.episodeIndices = List.copyOf(Objects.requireNonNull(episodeIndices, "episodeIndices"));
    }

    /** The entity's name. */
    public String getName() {
        return name;
    }

    /** The id of the entity type from the prompt's ENTITY TYPES. */
    public int getEntityTypeId() {
        return entityTypeId;
    }

    /** The episodes (0-based) the entity was found in. */
    public List<Integer> getEpisodeIndices() {
        return episodeIndices;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ExtractedEntity)) {
            return false;
        }
        ExtractedEntity other = (ExtractedEntity) o;
        return Objects.equals(name, other.name)
                && entityTypeId == other.entityTypeId
                && Objects.equals(episodeIndices, other.episodeIndices);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, entityTypeId, episodeIndices);
    }

    @Override
    public String toString() {
        return "ExtractedEntity{name=" + name + ", entityTypeId=" + entityTypeId + ", episodeIndices=" + episodeIndices + "}";
    }
}
