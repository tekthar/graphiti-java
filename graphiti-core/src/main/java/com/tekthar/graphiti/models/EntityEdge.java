// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A fact: a relationship from one entity (source) to another (target), with the time window in which it was true.
 *
 * <p>Facts are bi-temporal. {@code validAt} and {@code invalidAt} say when the fact was true in the world;
 * {@code createdAt} and {@code expiredAt} say when graphiti-java learned it and when it was superseded. Facts are
 * closed, never deleted, when contradicted.
 */
public final class EntityEdge extends Edge {
    private String name;
    private String fact;
    private float[] factEmbedding;
    private List<String> episodes = new ArrayList<>();
    private OffsetDateTime expiredAt;
    private OffsetDateTime validAt;
    private OffsetDateTime invalidAt;
    private OffsetDateTime referenceTime;
    private Map<String, Object> attributes = new LinkedHashMap<>();

    public EntityEdge(String groupId, String sourceNodeUuid, String targetNodeUuid, OffsetDateTime createdAt,
            String name, String fact) {
        super(groupId, sourceNodeUuid, targetNodeUuid, createdAt);
        this.name = Objects.requireNonNull(name, "name");
        this.fact = Objects.requireNonNull(fact, "fact");
    }

    /** The relationship's name, such as {@code WORKS_AT}. */
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    /** The fact in words, naming both entities. */
    public String getFact() {
        return fact;
    }

    public void setFact(String fact) {
        this.fact = Objects.requireNonNull(fact, "fact");
    }

    /** Embedding of the fact, or {@code null} if not generated or not loaded. */
    public float[] getFactEmbedding() {
        return factEmbedding;
    }

    public void setFactEmbedding(float[] factEmbedding) {
        this.factEmbedding = factEmbedding;
    }

    /** Ids of the episodes that state this fact. Mutable: the pipeline appends to it. */
    public List<String> getEpisodes() {
        return episodes;
    }

    public void setEpisodes(List<String> episodes) {
        this.episodes = new ArrayList<>(Objects.requireNonNull(episodes, "episodes"));
    }

    /** When graphiti-java marked the fact superseded, or {@code null}. */
    public OffsetDateTime getExpiredAt() {
        return expiredAt;
    }

    public void setExpiredAt(OffsetDateTime expiredAt) {
        this.expiredAt = expiredAt;
    }

    /** When the fact became true. */
    public OffsetDateTime getValidAt() {
        return validAt;
    }

    public void setValidAt(OffsetDateTime validAt) {
        this.validAt = validAt;
    }

    /** When the fact stopped being true, or {@code null} while still true. */
    public OffsetDateTime getInvalidAt() {
        return invalidAt;
    }

    public void setInvalidAt(OffsetDateTime invalidAt) {
        this.invalidAt = invalidAt;
    }

    /** The reference time of the episode that produced this fact. */
    public OffsetDateTime getReferenceTime() {
        return referenceTime;
    }

    public void setReferenceTime(OffsetDateTime referenceTime) {
        this.referenceTime = referenceTime;
    }

    /** Attributes extracted for the edge's custom type, keyed by attribute name. Mutable. */
    public Map<String, Object> getAttributes() {
        return attributes;
    }

    public void setAttributes(Map<String, Object> attributes) {
        this.attributes = new LinkedHashMap<>(Objects.requireNonNull(attributes, "attributes"));
    }
}
