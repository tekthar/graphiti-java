// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** An entity: a person, product, policy, concept and so on. */
public final class EntityNode extends Node {
    private float[] nameEmbedding;
    private String summary = "";
    private Map<String, Object> attributes = new LinkedHashMap<>();

    public EntityNode(String name, String groupId) {
        super(name, groupId);
    }

    /** Embedding of the name, or {@code null} if not generated or not loaded. */
    public float[] getNameEmbedding() {
        return nameEmbedding;
    }

    public void setNameEmbedding(float[] nameEmbedding) {
        this.nameEmbedding = nameEmbedding;
    }

    /** A summary of the entity built from its facts. It changes as episodes arrive. */
    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = Objects.requireNonNull(summary, "summary");
    }

    /** Attributes extracted for the entity's custom type, keyed by attribute name. Mutable. */
    public Map<String, Object> getAttributes() {
        return attributes;
    }

    public void setAttributes(Map<String, Object> attributes) {
        this.attributes = new LinkedHashMap<>(Objects.requireNonNull(attributes, "attributes"));
    }
}
