// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.time.OffsetDateTime;

/** Links an episode (source) to the next episode in the same saga (target). */
public final class NextEpisodeEdge extends Edge {
    public NextEpisodeEdge(String groupId, String sourceNodeUuid, String targetNodeUuid, OffsetDateTime createdAt) {
        super(groupId, sourceNodeUuid, targetNodeUuid, createdAt);
    }
}
