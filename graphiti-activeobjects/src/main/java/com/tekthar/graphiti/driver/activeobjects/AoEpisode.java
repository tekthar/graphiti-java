// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import net.java.ao.schema.Indexed;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

/** Table {@code GR_EPISODE}: episodes ({@link com.tekthar.graphiti.models.EpisodicNode}). */
@Table("GR_EPISODE")
public interface AoEpisode extends AoNode {
    /** {@code UUID}, indexed. */
    @Override
    @Indexed
    String getUuid();

    /** {@code GROUP_ID}, indexed. */
    @Override
    @Indexed
    String getGroupId();

    /** {@code SOURCE_TYPE}: the episode type's storage name ({@code message}, {@code json}, {@code text}, {@code fact_triple}). */
    String getSourceType();

    void setSourceType(String sourceType);

    /** {@code SOURCE_DESCRIPTION}. */
    @StringLength(StringLength.UNLIMITED)
    String getSourceDescription();

    void setSourceDescription(String sourceDescription);

    /** {@code CONTENT}. */
    @StringLength(StringLength.UNLIMITED)
    String getContent();

    void setContent(String content);

    /** {@code VALID_AT}: microseconds since the epoch, UTC. */
    long getValidAt();

    void setValidAt(long validAt);

    /** {@code ENTITY_EDGES}: a JSON array of fact ids. */
    @StringLength(StringLength.UNLIMITED)
    String getEntityEdges();

    void setEntityEdges(String entityEdges);

    /** {@code METADATA}: the episode metadata as a JSON object, or {@code NULL}. */
    @StringLength(StringLength.UNLIMITED)
    String getMetadata();

    void setMetadata(String metadata);
}
