// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the parameters of retrieve_episodes) (Graphiti v0.31.2), by way of
// graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.models.EpisodeType;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** The arguments of {@link Graphiti#retrieveEpisodes(RetrieveEpisodesRequest)} (upstream {@code retrieve_episodes}). */
public final class RetrieveEpisodesRequest {
    private final OffsetDateTime referenceTime;
    private final int lastN;
    private final List<String> groupIds;
    private final EpisodeType source;
    private final String saga;

    private RetrieveEpisodesRequest(Builder b) {
        this.referenceTime = Objects.requireNonNull(b.referenceTime, "referenceTime");
        this.lastN = b.lastN;
        this.groupIds = b.groupIds == null ? null : Collections.unmodifiableList(new ArrayList<>(b.groupIds));
        this.source = b.source;
        this.saga = b.saga;
    }

    /**
     * Starts a request.
     *
     * @param referenceTime only episodes valid at or before this time
     */
    public static Builder builder(OffsetDateTime referenceTime) {
        Builder b = new Builder();
        b.referenceTime = referenceTime;
        return b;
    }

    public OffsetDateTime getReferenceTime() {
        return referenceTime;
    }

    /** How many episodes; {@link Graphiti#EPISODE_WINDOW_LEN} by default. */
    public int getLastN() {
        return lastN;
    }

    /** The groups, or {@code null} for every group. */
    public List<String> getGroupIds() {
        return groupIds;
    }

    /** Only episodes of this kind, or {@code null}. */
    public EpisodeType getSource() {
        return source;
    }

    /** Only episodes in the saga with this name, or {@code null}. */
    public String getSaga() {
        return saga;
    }

    /** Builds a {@link RetrieveEpisodesRequest}. */
    public static final class Builder {
        private OffsetDateTime referenceTime;
        private int lastN = Graphiti.EPISODE_WINDOW_LEN;
        private List<String> groupIds;
        private EpisodeType source;
        private String saga;

        private Builder() {
        }

        /** How many episodes; {@link Graphiti#EPISODE_WINDOW_LEN} by default. */
        public Builder lastN(int value) {
            this.lastN = value;
            return this;
        }

        /** The groups; {@code null} (the default) means every group. */
        public Builder groupIds(List<String> value) {
            this.groupIds = value;
            return this;
        }

        /** Only episodes of this kind. */
        public Builder source(EpisodeType value) {
            this.source = value;
            return this;
        }

        /** Only episodes in the saga with this name. */
        public Builder saga(String value) {
            this.saga = value;
            return this;
        }

        public RetrieveEpisodesRequest build() {
            return new RetrieveEpisodesRequest(this);
        }
    }
}
