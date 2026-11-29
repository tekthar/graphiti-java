// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import net.java.ao.schema.Indexed;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

/** Table {@code GR_FACT}: facts ({@link com.tekthar.graphiti.models.EntityEdge}). */
@Table("GR_FACT")
public interface AoFact extends AoEdge {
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

    /** {@code FACT_NAME}: the relation type, such as {@code WORKS_AT}. */
    @StringLength(StringLength.UNLIMITED)
    String getFactName();

    void setFactName(String factName);

    /** {@code FACT}. */
    @StringLength(StringLength.UNLIMITED)
    String getFact();

    void setFact(String fact);

    /** {@code EMBEDDING}: the fact embedding, or {@code NULL}. */
    @StringLength(StringLength.UNLIMITED)
    String getEmbedding();

    void setEmbedding(String embedding);

    /** {@code EPISODES}: a JSON array of episode ids. */
    @StringLength(StringLength.UNLIMITED)
    String getEpisodes();

    void setEpisodes(String episodes);

    /** {@code EXPIRED_AT}: microseconds since the epoch, or {@code NULL}. */
    Long getExpiredAt();

    void setExpiredAt(Long expiredAt);

    /** {@code VALID_AT}: microseconds since the epoch, or {@code NULL}. */
    Long getValidAt();

    void setValidAt(Long validAt);

    /** {@code INVALID_AT}: microseconds since the epoch, or {@code NULL}. */
    Long getInvalidAt();

    void setInvalidAt(Long invalidAt);

    /** {@code REFERENCE_TIME}: microseconds since the epoch, or {@code NULL}. */
    Long getReferenceTime();

    void setReferenceTime(Long referenceTime);

    /** {@code ATTRS}: the attributes, a JSON object. */
    @StringLength(StringLength.UNLIMITED)
    String getAttrs();

    void setAttrs(String attrs);
}
