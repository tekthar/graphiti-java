// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import java.util.Objects;

/** A neighbouring entity in the entity projection, and how many facts join it to the key entity. */
public final class Neighbor {
    private final String nodeUuid;
    private final int edgeCount;

    public Neighbor(String nodeUuid, int edgeCount) {
        this.nodeUuid = Objects.requireNonNull(nodeUuid, "nodeUuid");
        this.edgeCount = edgeCount;
    }

    public String getNodeUuid() {
        return nodeUuid;
    }

    public int getEdgeCount() {
        return edgeCount;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Neighbor && ((Neighbor) o).nodeUuid.equals(nodeUuid)
                && ((Neighbor) o).edgeCount == edgeCount;
    }

    @Override
    public int hashCode() {
        return nodeUuid.hashCode() * 31 + edgeCount;
    }

    @Override
    public String toString() {
        return "Neighbor{nodeUuid=" + nodeUuid + ", edgeCount=" + edgeCount + "}";
    }
}
