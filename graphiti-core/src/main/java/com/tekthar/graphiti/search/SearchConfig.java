// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import java.util.Objects;

/**
 * What to search and how. Each scope (facts, entities, episodes, communities) is searched only when its config is
 * set. Immutable: derive a changed copy with {@link #toBuilder()}, for example
 * {@code SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF.toBuilder().limit(5).build()}.
 */
public final class SearchConfig {
    private final EdgeSearchConfig edgeConfig;
    private final NodeSearchConfig nodeConfig;
    private final EpisodeSearchConfig episodeConfig;
    private final CommunitySearchConfig communityConfig;
    private final int limit;
    private final double rerankerMinScore;

    private SearchConfig(Builder b) {
        this.edgeConfig = b.edgeConfig;
        this.nodeConfig = b.nodeConfig;
        this.episodeConfig = b.episodeConfig;
        this.communityConfig = b.communityConfig;
        this.limit = b.limit;
        this.rerankerMinScore = b.rerankerMinScore;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A builder pre-filled with this config's values. */
    public Builder toBuilder() {
        return new Builder().edgeConfig(edgeConfig).nodeConfig(nodeConfig).episodeConfig(episodeConfig)
                .communityConfig(communityConfig).limit(limit).rerankerMinScore(rerankerMinScore);
    }

    /** Fact search, or {@code null} to skip facts. */
    public EdgeSearchConfig getEdgeConfig() {
        return edgeConfig;
    }

    /** Entity search, or {@code null} to skip entities. */
    public NodeSearchConfig getNodeConfig() {
        return nodeConfig;
    }

    /** Episode search, or {@code null} to skip episodes. */
    public EpisodeSearchConfig getEpisodeConfig() {
        return episodeConfig;
    }

    /** Community search, or {@code null} to skip communities. */
    public CommunitySearchConfig getCommunityConfig() {
        return communityConfig;
    }

    /** The maximum number of results per scope; {@link SearchDefaults#DEFAULT_SEARCH_LIMIT} by default. */
    public int getLimit() {
        return limit;
    }

    /** Results the reranker scores below this are dropped; 0 by default. */
    public double getRerankerMinScore() {
        return rerankerMinScore;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof SearchConfig)) {
            return false;
        }
        SearchConfig x = (SearchConfig) o;
        return Objects.equals(edgeConfig, x.edgeConfig) && Objects.equals(nodeConfig, x.nodeConfig)
                && Objects.equals(episodeConfig, x.episodeConfig) && Objects.equals(communityConfig, x.communityConfig)
                && limit == x.limit && Double.compare(rerankerMinScore, x.rerankerMinScore) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(edgeConfig, nodeConfig, episodeConfig, communityConfig, limit, rerankerMinScore);
    }

    @Override
    public String toString() {
        return "SearchConfig{edgeConfig=" + edgeConfig + ", nodeConfig=" + nodeConfig + ", episodeConfig="
                + episodeConfig + ", communityConfig=" + communityConfig + ", limit=" + limit + ", rerankerMinScore="
                + rerankerMinScore + "}";
    }

    /** Builds {@link SearchConfig}. */
    public static final class Builder {
        private EdgeSearchConfig edgeConfig;
        private NodeSearchConfig nodeConfig;
        private EpisodeSearchConfig episodeConfig;
        private CommunitySearchConfig communityConfig;
        private int limit = SearchDefaults.DEFAULT_SEARCH_LIMIT;
        private double rerankerMinScore;

        public Builder edgeConfig(EdgeSearchConfig value) {
            this.edgeConfig = value;
            return this;
        }

        public Builder nodeConfig(NodeSearchConfig value) {
            this.nodeConfig = value;
            return this;
        }

        public Builder episodeConfig(EpisodeSearchConfig value) {
            this.episodeConfig = value;
            return this;
        }

        public Builder communityConfig(CommunitySearchConfig value) {
            this.communityConfig = value;
            return this;
        }

        public Builder limit(int value) {
            this.limit = value;
            return this;
        }

        public Builder rerankerMinScore(double value) {
            this.rerankerMinScore = value;
            return this;
        }

        public SearchConfig build() {
            return new SearchConfig(this);
        }
    }
}
