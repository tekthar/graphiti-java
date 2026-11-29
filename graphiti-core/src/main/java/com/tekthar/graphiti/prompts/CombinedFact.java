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

/** A fact found by {@code extract_nodes_and_edges.extract_message}. */
@JsonClassDescription("Relationship fact extracted by the combined node+edge extraction prompt.")
public final class CombinedFact {
    @JsonProperty(value = "source_entity_name", required = true)
    @JsonPropertyDescription("The name of the source entity. MUST exactly match an entity `name` in extracted_entities (including value-like endpoints such as versions).")
    private String sourceEntityName;

    @JsonProperty(value = "target_entity_name", required = true)
    @JsonPropertyDescription("The name of the target entity. MUST exactly match an entity `name` in extracted_entities (including value-like endpoints such as versions).")
    private String targetEntityName;

    @JsonProperty(value = "relation_type", required = true)
    @JsonPropertyDescription("The type of relationship between the entities, in SCREAMING_SNAKE_CASE (e.g., WORKS_AT, LIVES_IN, IS_FRIENDS_WITH)")
    private String relationType;

    @JsonProperty(value = "fact", required = true)
    @JsonPropertyDescription("A self-contained natural language description of the relationship, paraphrased from the source text with all specific details preserved")
    private String fact;

    @JsonProperty("episode_indices")
    @JsonPropertyDescription("List of episode numbers (0-indexed) that this fact was derived from. When processing a single episode, this should be [0].")
    private List<Integer> episodeIndices = List.of(0);

    private CombinedFact() {
    }

    public CombinedFact(String sourceEntityName, String targetEntityName, String relationType, String fact, List<Integer> episodeIndices) {
        this.sourceEntityName = Objects.requireNonNull(sourceEntityName, "sourceEntityName");
        this.targetEntityName = Objects.requireNonNull(targetEntityName, "targetEntityName");
        this.relationType = Objects.requireNonNull(relationType, "relationType");
        this.fact = Objects.requireNonNull(fact, "fact");
        this.episodeIndices = List.copyOf(Objects.requireNonNull(episodeIndices, "episodeIndices"));
    }

    /** The source entity. */
    public String getSourceEntityName() {
        return sourceEntityName;
    }

    /** The target entity. */
    public String getTargetEntityName() {
        return targetEntityName;
    }

    /** The relation type. */
    public String getRelationType() {
        return relationType;
    }

    /** The fact. */
    public String getFact() {
        return fact;
    }

    /** The episodes (0-based) the fact was derived from. */
    public List<Integer> getEpisodeIndices() {
        return episodeIndices;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CombinedFact)) {
            return false;
        }
        CombinedFact other = (CombinedFact) o;
        return Objects.equals(sourceEntityName, other.sourceEntityName)
                && Objects.equals(targetEntityName, other.targetEntityName)
                && Objects.equals(relationType, other.relationType)
                && Objects.equals(fact, other.fact)
                && Objects.equals(episodeIndices, other.episodeIndices);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sourceEntityName, targetEntityName, relationType, fact, episodeIndices);
    }

    @Override
    public String toString() {
        return "CombinedFact{sourceEntityName=" + sourceEntityName + ", targetEntityName=" + targetEntityName + ", relationType=" + relationType + ", fact=" + fact + ", episodeIndices=" + episodeIndices + "}";
    }
}
