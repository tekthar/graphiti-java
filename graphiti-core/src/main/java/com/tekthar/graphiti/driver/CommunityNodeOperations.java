// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.CommunityNode;

/** Community storage. */
public interface CommunityNodeOperations extends NodeOperations<CommunityNode> {
    /**
     * Loads {@link CommunityNode#getNameEmbedding()} from storage.
     *
     * @throws com.tekthar.graphiti.NodeNotFoundException the community does not exist
     */
    void loadNameEmbedding(CommunityNode node);
}
