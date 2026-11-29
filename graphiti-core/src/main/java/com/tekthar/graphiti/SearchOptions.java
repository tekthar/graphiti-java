// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the parameters of search) (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.search.EpisodeAccessFilter;
import com.tekthar.graphiti.search.SearchDefaults;
import com.tekthar.graphiti.search.SearchFilters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The options of {@link Graphiti#search(String, SearchOptions)}, the fact search (upstream {@code search}). */
public final class SearchOptions {
    /** No options: every group, {@link SearchDefaults#DEFAULT_SEARCH_LIMIT} facts, no filters. */
    public static final SearchOptions DEFAULT = builder().build();

    private final String centerNodeUuid;
    private final List<String> groupIds;
    private final int numResults;
    private final SearchFilters searchFilter;
    private final EpisodeAccessFilter episodeAccessFilter;

    private SearchOptions(Builder b) {
        this.centerNodeUuid = b.centerNodeUuid;
        this.groupIds = b.groupIds == null ? null : Collections.unmodifiableList(new ArrayList<>(b.groupIds));
        this.numResults = b.numResults;
        this.searchFilter = b.searchFilter;
        this.episodeAccessFilter = b.episodeAccessFilter;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Rerank by graph distance to this entity, or {@code null} to fuse with RRF. */
    public String getCenterNodeUuid() {
        return centerNodeUuid;
    }

    /** The groups to search; {@code null} means every group. */
    public List<String> getGroupIds() {
        return groupIds;
    }

    /** How many facts. */
    public int getNumResults() {
        return numResults;
    }

    /** Filters, or {@code null} for none. */
    public SearchFilters getSearchFilter() {
        return searchFilter;
    }

    /** Hides facts behind episodes the caller may not read, before the limit, or {@code null}. */
    public EpisodeAccessFilter getEpisodeAccessFilter() {
        return episodeAccessFilter;
    }

    /** Builds {@link SearchOptions}. */
    public static final class Builder {
        private String centerNodeUuid;
        private List<String> groupIds;
        private int numResults = SearchDefaults.DEFAULT_SEARCH_LIMIT;
        private SearchFilters searchFilter;
        private EpisodeAccessFilter episodeAccessFilter;

        private Builder() {
        }

        /** Rerank by graph distance to this entity. */
        public Builder centerNodeUuid(String value) {
            this.centerNodeUuid = value;
            return this;
        }

        /** The groups to search; {@code null} (the default) means every group. */
        public Builder groupIds(List<String> value) {
            this.groupIds = value;
            return this;
        }

        /** How many facts; {@link SearchDefaults#DEFAULT_SEARCH_LIMIT} by default. */
        public Builder numResults(int value) {
            this.numResults = value;
            return this;
        }

        /** Filters. */
        public Builder searchFilter(SearchFilters value) {
            this.searchFilter = value;
            return this;
        }

        /** Hides facts behind episodes the caller may not read, before the limit. A graphiti-net addition. */
        public Builder episodeAccessFilter(EpisodeAccessFilter value) {
            this.episodeAccessFilter = value;
            return this;
        }

        public SearchOptions build() {
            return new SearchOptions(this);
        }
    }
}
