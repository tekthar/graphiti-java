// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import net.java.ao.schema.Indexed;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

/** Table {@code GR_COMMUNITY}: communities ({@link com.tekthar.graphiti.models.CommunityNode}). */
@Table("GR_COMMUNITY")
public interface AoCommunity extends AoNode {
    /** {@code UUID}, indexed. */
    @Override
    @Indexed
    String getUuid();

    /** {@code GROUP_ID}, indexed. */
    @Override
    @Indexed
    String getGroupId();

    /** {@code SUMMARY}. */
    @StringLength(StringLength.UNLIMITED)
    String getSummary();

    void setSummary(String summary);

    /** {@code EMBEDDING}: the name embedding, or {@code NULL}. */
    @StringLength(StringLength.UNLIMITED)
    String getEmbedding();

    void setEmbedding(String embedding);
}
