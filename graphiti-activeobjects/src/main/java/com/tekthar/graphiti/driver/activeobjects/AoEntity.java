// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import net.java.ao.schema.Indexed;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

/** Table {@code GR_ENTITY}: entities ({@link com.tekthar.graphiti.models.EntityNode}). */
@Table("GR_ENTITY")
public interface AoEntity extends AoNode {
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

    /** {@code ATTRS}: the attributes, a JSON object. */
    @StringLength(StringLength.UNLIMITED)
    String getAttrs();

    void setAttrs(String attrs);

    /** {@code EMBEDDING}: the name embedding (base64 of little-endian float32 with an {@code f32:} prefix), or {@code NULL}. */
    @StringLength(StringLength.UNLIMITED)
    String getEmbedding();

    void setEmbedding(String embedding);
}
