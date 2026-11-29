// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.time.OffsetDateTime;
import java.util.Objects;

/** An edge in the graph. Storage operations live in the graph driver, not on the edge. */
public abstract class Edge {
    private String uuid = Node.newUuid();
    private String groupId;
    private String sourceNodeUuid;
    private String targetNodeUuid;
    private OffsetDateTime createdAt;

    /** Upstream has no default creation time for edges, so it is required. */
    protected Edge(String groupId, String sourceNodeUuid, String targetNodeUuid, OffsetDateTime createdAt) {
        this.groupId = Objects.requireNonNull(groupId, "groupId");
        this.sourceNodeUuid = Objects.requireNonNull(sourceNodeUuid, "sourceNodeUuid");
        this.targetNodeUuid = Objects.requireNonNull(targetNodeUuid, "targetNodeUuid");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    /** The edge's id: a UUID string, as upstream. */
    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = Objects.requireNonNull(uuid, "uuid");
    }

    /** The graph partition the edge belongs to. */
    public String getGroupId() {
        return groupId;
    }

    public void setGroupId(String groupId) {
        this.groupId = Objects.requireNonNull(groupId, "groupId");
    }

    /** The node the edge starts from. */
    public String getSourceNodeUuid() {
        return sourceNodeUuid;
    }

    public void setSourceNodeUuid(String sourceNodeUuid) {
        this.sourceNodeUuid = Objects.requireNonNull(sourceNodeUuid, "sourceNodeUuid");
    }

    /** The node the edge points to. */
    public String getTargetNodeUuid() {
        return targetNodeUuid;
    }

    public void setTargetNodeUuid(String targetNodeUuid) {
        this.targetNodeUuid = Objects.requireNonNull(targetNodeUuid, "targetNodeUuid");
    }

    /** When graphiti-java recorded the edge. */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "{uuid=" + uuid + ", source=" + sourceNodeUuid + ", target="
                + targetNodeUuid + ", groupId=" + groupId + "}";
    }
}
