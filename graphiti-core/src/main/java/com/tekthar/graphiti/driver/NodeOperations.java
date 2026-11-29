// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.Node;

/** Storage for one node type. */
public interface NodeOperations<T extends Node> extends RecordOperations<T> {
    /** Deletes every node of this type in the group, and every edge that touches them. */
    void deleteByGroupId(String groupId);
}
