// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.time.OffsetDateTime;

/** Links an episode (source) to an entity it mentions (target). */
public final class EpisodicEdge extends Edge {
    public EpisodicEdge(String groupId, String sourceNodeUuid, String targetNodeUuid, OffsetDateTime createdAt) {
        super(groupId, sourceNodeUuid, targetNodeUuid, createdAt);
    }
}
