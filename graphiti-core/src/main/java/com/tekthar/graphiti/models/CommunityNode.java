// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.util.Objects;

/** A community: a cluster of related entities with a summary. */
public final class CommunityNode extends Node {
    private float[] nameEmbedding;
    private String summary = "";

    public CommunityNode(String name, String groupId) {
        super(name, groupId);
    }

    /** Embedding of the name, or {@code null} if not generated or not loaded. */
    public float[] getNameEmbedding() {
        return nameEmbedding;
    }

    public void setNameEmbedding(float[] nameEmbedding) {
        this.nameEmbedding = nameEmbedding;
    }

    /** A summary of the member entities. */
    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = Objects.requireNonNull(summary, "summary");
    }
}
