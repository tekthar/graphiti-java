// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;
import java.util.Objects;

/** A fact found by {@code extract_edges.edge} (upstream model {@code Edge}). */
@SchemaTitle("Edge")
public final class ExtractedEdge {
    @JsonProperty(value = "source_entity_name", required = true)
    @JsonPropertyDescription("The name of the source entity from the ENTITIES list")
    private String sourceEntityName;

    @JsonProperty(value = "target_entity_name", required = true)
    @JsonPropertyDescription("The name of the target entity from the ENTITIES list")
    private String targetEntityName;

    @JsonProperty(value = "relation_type", required = true)
    @JsonPropertyDescription("The type of relationship between the entities, in SCREAMING_SNAKE_CASE (e.g., WORKS_AT, LIVES_IN, IS_FRIENDS_WITH)")
    private String relationType;

    @JsonProperty(value = "fact", required = true)
    @JsonPropertyDescription("A natural language description of the relationship between the entities, paraphrased from the source text")
    private String fact;

    @JsonProperty("valid_at")
    @JsonPropertyDescription("The date and time when the relationship or assertion described by the edge fact became true or was established. Future-tense plans/promises use the statement reference time, not the future occurrence date. Use ISO 8601 format (YYYY-MM-DDTHH:MM:SS.SSSSSSZ)")
    @Nullable
    private String validAt;

    @JsonProperty("invalid_at")
    @JsonPropertyDescription("The date and time when the relationship described by the edge fact stopped being true or ended. Soft deadlines are not invalid_at values. Use ISO 8601 format (YYYY-MM-DDTHH:MM:SS.SSSSSSZ)")
    @Nullable
    private String invalidAt;

    @JsonProperty("episode_indices")
    @JsonPropertyDescription("List of episode numbers (0-indexed) that this fact was derived from. When processing a single episode, this should be [0].")
    private List<Integer> episodeIndices = List.of(0);

    private ExtractedEdge() {
    }

    public ExtractedEdge(String sourceEntityName, String targetEntityName, String relationType, String fact, String validAt, String invalidAt, List<Integer> episodeIndices) {
        this.sourceEntityName = Objects.requireNonNull(sourceEntityName, "sourceEntityName");
        this.targetEntityName = Objects.requireNonNull(targetEntityName, "targetEntityName");
        this.relationType = Objects.requireNonNull(relationType, "relationType");
        this.fact = Objects.requireNonNull(fact, "fact");
        this.validAt = validAt;
        this.invalidAt = invalidAt;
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

    /** The relation type, in SCREAMING_SNAKE_CASE. */
    public String getRelationType() {
        return relationType;
    }

    /** The fact. */
    public String getFact() {
        return fact;
    }

    /** When the fact became true, as ISO 8601 text, or {@code null}. */
    public String getValidAt() {
        return validAt;
    }

    /** When the fact stopped being true, as ISO 8601 text, or {@code null}. */
    public String getInvalidAt() {
        return invalidAt;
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
        if (!(o instanceof ExtractedEdge)) {
            return false;
        }
        ExtractedEdge other = (ExtractedEdge) o;
        return Objects.equals(sourceEntityName, other.sourceEntityName)
                && Objects.equals(targetEntityName, other.targetEntityName)
                && Objects.equals(relationType, other.relationType)
                && Objects.equals(fact, other.fact)
                && Objects.equals(validAt, other.validAt)
                && Objects.equals(invalidAt, other.invalidAt)
                && Objects.equals(episodeIndices, other.episodeIndices);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sourceEntityName, targetEntityName, relationType, fact, validAt, invalidAt, episodeIndices);
    }

    @Override
    public String toString() {
        return "ExtractedEdge{sourceEntityName=" + sourceEntityName + ", targetEntityName=" + targetEntityName + ", relationType=" + relationType + ", fact=" + fact + ", validAt=" + validAt + ", invalidAt=" + invalidAt + ", episodeIndices=" + episodeIndices + "}";
    }
}
