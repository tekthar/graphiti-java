// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.time.OffsetDateTime;
import java.util.Objects;

/**
 * A saga: an ordered chain of episodes, such as one conversation, with a summary. Episodes join a saga through
 * {@link HasEpisodeEdge} and are chained in order by {@link NextEpisodeEdge}.
 *
 * <p>Upstream's private counters for summary diagnostics ({@code _summary_episodes_fetched} and so on) are kept here
 * too; {@code Graphiti.summarizeSaga} sets them. They are not stored.
 */
public final class SagaNode extends Node {
    private String summary = "";
    private String firstEpisodeUuid;
    private String lastEpisodeUuid;
    private OffsetDateTime lastSummarizedAt;
    private OffsetDateTime lastSummarizedEpisodeValidAt;
    private int summaryEpisodesFetched;
    private int summaryEpisodesSelected;
    private int summaryEpisodesSkipped;
    private int summarySelectedEpisodeBytes;

    public SagaNode(String name, String groupId) {
        super(name, groupId);
    }

    /** A summary of the saga's episodes. */
    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = Objects.requireNonNull(summary, "summary");
    }

    /** The first episode in the saga. */
    public String getFirstEpisodeUuid() {
        return firstEpisodeUuid;
    }

    public void setFirstEpisodeUuid(String firstEpisodeUuid) {
        this.firstEpisodeUuid = firstEpisodeUuid;
    }

    /** The latest episode in the saga. */
    public String getLastEpisodeUuid() {
        return lastEpisodeUuid;
    }

    public void setLastEpisodeUuid(String lastEpisodeUuid) {
        this.lastEpisodeUuid = lastEpisodeUuid;
    }

    /** When the summary was last updated (ingestion time). */
    public OffsetDateTime getLastSummarizedAt() {
        return lastSummarizedAt;
    }

    public void setLastSummarizedAt(OffsetDateTime lastSummarizedAt) {
        this.lastSummarizedAt = lastSummarizedAt;
    }

    /** The latest episode reference time ({@link EpisodicNode#getValidAt()}) the summary covers. */
    public OffsetDateTime getLastSummarizedEpisodeValidAt() {
        return lastSummarizedEpisodeValidAt;
    }

    public void setLastSummarizedEpisodeValidAt(OffsetDateTime lastSummarizedEpisodeValidAt) {
        this.lastSummarizedEpisodeValidAt = lastSummarizedEpisodeValidAt;
    }

    /** Episodes the last summary run fetched (upstream {@code _summary_episodes_fetched}). */
    public int getSummaryEpisodesFetched() {
        return summaryEpisodesFetched;
    }

    public void setSummaryEpisodesFetched(int value) {
        this.summaryEpisodesFetched = value;
    }

    /** Episodes the last summary run sent to the LLM (upstream {@code _summary_episodes_selected}). */
    public int getSummaryEpisodesSelected() {
        return summaryEpisodesSelected;
    }

    public void setSummaryEpisodesSelected(int value) {
        this.summaryEpisodesSelected = value;
    }

    /** Fetched episodes left for a later run (upstream {@code _summary_episodes_skipped}). */
    public int getSummaryEpisodesSkipped() {
        return summaryEpisodesSkipped;
    }

    public void setSummaryEpisodesSkipped(int value) {
        this.summaryEpisodesSkipped = value;
    }

    /** UTF-8 bytes of the selected episodes (upstream {@code _summary_selected_episode_bytes}). */
    public int getSummarySelectedEpisodeBytes() {
        return summarySelectedEpisodeBytes;
    }

    public void setSummarySelectedEpisodeBytes(int value) {
        this.summarySelectedEpisodeBytes = value;
    }
}
