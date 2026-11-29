// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the parameters of search_) (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.search.EpisodeAccessFilter;
import com.tekthar.graphiti.search.SearchFilters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The options of the configurable search, {@link Graphiti#search(String, com.tekthar.graphiti.search.SearchConfig,
 * AdvancedSearchOptions)} and {@link Graphiti#searchAdvanced} (upstream {@code search_}).
 */
public final class AdvancedSearchOptions {
    /** No options: every group, no centre node, no filters. */
    public static final AdvancedSearchOptions DEFAULT = builder().build();

    private final List<String> groupIds;
    private final String centerNodeUuid;
    private final List<String> bfsOriginNodeUuids;
    private final SearchFilters searchFilter;
    private final float[] queryVector;
    private final EpisodeAccessFilter episodeAccessFilter;

    private AdvancedSearchOptions(Builder b) {
        this.groupIds = b.groupIds == null ? null : Collections.unmodifiableList(new ArrayList<>(b.groupIds));
        this.centerNodeUuid = b.centerNodeUuid;
        this.bfsOriginNodeUuids = b.bfsOriginNodeUuids == null ? null
                : Collections.unmodifiableList(new ArrayList<>(b.bfsOriginNodeUuids));
        this.searchFilter = b.searchFilter;
        this.queryVector = b.queryVector == null ? null : b.queryVector.clone();
        this.episodeAccessFilter = b.episodeAccessFilter;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** The groups to search; {@code null} means every group. */
    public List<String> getGroupIds() {
        return groupIds;
    }

    /** The centre entity for node-distance reranking, or {@code null}. */
    public String getCenterNodeUuid() {
        return centerNodeUuid;
    }

    /** Where breadth-first search starts, or {@code null}. */
    public List<String> getBfsOriginNodeUuids() {
        return bfsOriginNodeUuids;
    }

    /** Filters, or {@code null} for none. */
    public SearchFilters getSearchFilter() {
        return searchFilter;
    }

    /** A precomputed query embedding, or {@code null}. */
    public float[] getQueryVector() {
        return queryVector == null ? null : queryVector.clone();
    }

    /** Hides results behind episodes the caller may not read, before the limit, or {@code null}. */
    public EpisodeAccessFilter getEpisodeAccessFilter() {
        return episodeAccessFilter;
    }

    /** Builds {@link AdvancedSearchOptions}. */
    public static final class Builder {
        private List<String> groupIds;
        private String centerNodeUuid;
        private List<String> bfsOriginNodeUuids;
        private SearchFilters searchFilter;
        private float[] queryVector;
        private EpisodeAccessFilter episodeAccessFilter;

        private Builder() {
        }

        /** The groups to search; {@code null} (the default) means every group. */
        public Builder groupIds(List<String> value) {
            this.groupIds = value;
            return this;
        }

        /** The centre entity for node-distance reranking. */
        public Builder centerNodeUuid(String value) {
            this.centerNodeUuid = value;
            return this;
        }

        /** Where breadth-first search starts. */
        public Builder bfsOriginNodeUuids(List<String> value) {
            this.bfsOriginNodeUuids = value;
            return this;
        }

        /** Filters. */
        public Builder searchFilter(SearchFilters value) {
            this.searchFilter = value;
            return this;
        }

        /** A precomputed query embedding; skips the embedder. */
        public Builder queryVector(float[] value) {
            this.queryVector = value;
            return this;
        }

        /** Hides results behind episodes the caller may not read, before the limit. A graphiti-net addition. */
        public Builder episodeAccessFilter(EpisodeAccessFilter value) {
            this.episodeAccessFilter = value;
            return this;
        }

        public AdvancedSearchOptions build() {
            return new AdvancedSearchOptions(this);
        }
    }
}
