// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import com.tekthar.graphiti.utils.DateTimeUtils;
import com.tekthar.graphiti.utils.Validation;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A node in the graph. Storage operations live in the graph driver, not on the node. */
public abstract class Node {
    private String uuid = newUuid();
    private String name;
    private String groupId;
    private List<String> labels = Collections.emptyList();
    private OffsetDateTime createdAt = DateTimeUtils.utcNow();

    protected Node(String name, String groupId) {
        this.name = Objects.requireNonNull(name, "name");
        this.groupId = Objects.requireNonNull(groupId, "groupId");
    }

    /** A new random id, as upstream's {@code str(uuid4())}. */
    public static String newUuid() {
        return UUID.randomUUID().toString();
    }

    /** The node's id: a UUID string, as upstream. */
    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = Objects.requireNonNull(uuid, "uuid");
    }

    /** The node's name. */
    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    /** The graph partition the node belongs to, for example one user or tenant. */
    public String getGroupId() {
        return groupId;
    }

    public void setGroupId(String groupId) {
        this.groupId = Objects.requireNonNull(groupId, "groupId");
    }

    /** Type labels, such as a custom entity type's name. Unmodifiable. */
    public List<String> getLabels() {
        return labels;
    }

    /**
     * Sets the type labels.
     *
     * @throws com.tekthar.graphiti.NodeLabelValidationException a label is not a safe identifier
     */
    public void setLabels(List<String> labels) {
        Objects.requireNonNull(labels, "labels");
        Validation.validateNodeLabels(labels);
        this.labels = Collections.unmodifiableList(new ArrayList<>(labels));
    }

    /** When graphiti-java recorded the node. */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "{uuid=" + uuid + ", name=" + name + ", groupId=" + groupId + "}";
    }
}
