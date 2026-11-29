// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import net.java.ao.Entity;

/**
 * Columns every graph table has. Not a table itself: the nine tables extend {@link AoNode} or {@link AoEdge}.
 * The {@code ID} primary key is Active Objects' own; records are identified by {@code UUID}.
 *
 * <p>Active Objects creates an {@code @Indexed} column's index on the table of the interface that declares the
 * getter, so each table re-declares its indexed getters ({@code getUuid}, {@code getGroupId}, and for edges
 * {@code getSourceUuid} and {@code getTargetUuid}) with the annotation.
 */
public interface AoRecord extends Entity {
    /** {@code UUID}: the record id. Not unique: an upsert deletes and re-inserts in one transaction. */
    String getUuid();

    void setUuid(String uuid);

    /** {@code GROUP_ID}. */
    String getGroupId();

    void setGroupId(String groupId);

    /** {@code CREATED_AT}: microseconds since the epoch, UTC. */
    long getCreatedAt();

    void setCreatedAt(long createdAt);
}
