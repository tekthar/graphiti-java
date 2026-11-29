// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.time.OffsetDateTime;

/** Links a community (source) to a member entity or sub-community (target). */
public final class CommunityEdge extends Edge {
    public CommunityEdge(String groupId, String sourceNodeUuid, String targetNodeUuid, OffsetDateTime createdAt) {
        super(groupId, sourceNodeUuid, targetNodeUuid, createdAt);
    }
}
