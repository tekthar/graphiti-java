// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/namespaces/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.namespaces;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.NodeOperations;
import com.tekthar.graphiti.models.Node;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Storage operations for one node type.
 *
 * @param <T> the node type
 */
public abstract class NodeRecordNamespace<T extends Node> extends RecordNamespace<T> {
    private final NodeOperations<T> ops;

    NodeRecordNamespace(NodeOperations<T> ops, Executor executor) {
        super(ops, executor);
        this.ops = ops;
    }

    /**
     * Deletes every node of this type in the group, with the edges that touch them (upstream
     * {@code delete_by_group_id}). Use {@code Graphiti.clearData} to delete everything in a group.
     */
    public final CompletableFuture<Void> deleteByGroupId(String groupId) {
        return deleteByGroupId(groupId, null);
    }

    /** As {@link #deleteByGroupId(String)}. */
    public final CompletableFuture<Void> deleteByGroupId(String groupId, CancellationToken cancellationToken) {
        return run(cancellationToken, token -> ops.deleteByGroupId(Objects.requireNonNull(groupId, "groupId")));
    }
}
