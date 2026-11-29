// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.time.OffsetDateTime;

/** Links a saga (source) to one of its episodes (target). */
public final class HasEpisodeEdge extends Edge {
    public HasEpisodeEdge(String groupId, String sourceNodeUuid, String targetNodeUuid, OffsetDateTime createdAt) {
        super(groupId, sourceNodeUuid, targetNodeUuid, createdAt);
    }
}
