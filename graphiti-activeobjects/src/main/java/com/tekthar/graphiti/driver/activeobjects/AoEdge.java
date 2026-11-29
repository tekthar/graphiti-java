// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;


/** Columns every edge table has. Not a table itself. */
public interface AoEdge extends AoRecord {
    /** {@code SOURCE_UUID}: the id of the node the edge starts at. */
    String getSourceUuid();

    void setSourceUuid(String sourceUuid);

    /** {@code TARGET_UUID}: the id of the node the edge ends at. */
    String getTargetUuid();

    void setTargetUuid(String targetUuid);
}
