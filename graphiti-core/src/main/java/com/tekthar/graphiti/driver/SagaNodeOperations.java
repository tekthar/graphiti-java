// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.SagaNode;

/** Saga storage. */
public interface SagaNodeOperations extends NodeOperations<SagaNode> {
    /** The saga with this name in this group, or {@code null}. */
    SagaNode getByName(String name, String groupId);

    /**
     * The id of the saga's latest episode other than {@code currentEpisodeUuid} (by {@code validAt}, then
     * {@code createdAt}, both descending), or {@code null}.
     */
    String getPreviousEpisodeUuid(String sagaUuid, String currentEpisodeUuid);
}
