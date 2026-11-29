// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import net.java.ao.schema.Indexed;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

/** Table {@code GR_SAGA}: sagas ({@link com.tekthar.graphiti.models.SagaNode}). */
@Table("GR_SAGA")
public interface AoSaga extends AoNode {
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

    /** {@code FIRST_EPISODE_UUID}, or {@code NULL}. */
    String getFirstEpisodeUuid();

    void setFirstEpisodeUuid(String firstEpisodeUuid);

    /** {@code LAST_EPISODE_UUID}, or {@code NULL}. */
    String getLastEpisodeUuid();

    void setLastEpisodeUuid(String lastEpisodeUuid);

    /** {@code LAST_SUMMARIZED_AT}: microseconds since the epoch, or {@code NULL}. */
    Long getLastSummarizedAt();

    void setLastSummarizedAt(Long lastSummarizedAt);

    /** {@code SUMMARIZED_VALID_AT}: the last summarised episode's valid time in microseconds, or {@code NULL}. */
    Long getSummarizedValidAt();

    void setSummarizedValidAt(Long summarizedValidAt);
}
