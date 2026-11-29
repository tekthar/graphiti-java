// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import net.java.ao.schema.Indexed;
import net.java.ao.schema.Table;

/** Table {@code GR_NEXT_EP}: the episode chain ({@link com.tekthar.graphiti.models.NextEpisodeEdge}). */
@Table("GR_NEXT_EP")
public interface AoNextEpisode extends AoEdge {
    /** {@code UUID}, indexed. */
    @Override
    @Indexed
    String getUuid();

    /** {@code GROUP_ID}, indexed. */
    @Override
    @Indexed
    String getGroupId();

    /** {@code SOURCE_UUID}, indexed. */
    @Override
    @Indexed
    String getSourceUuid();

    /** {@code TARGET_UUID}, indexed. */
    @Override
    @Indexed
    String getTargetUuid();
}
