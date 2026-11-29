// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Settings for searching communities. Immutable; build one with {@link #builder()} or derive one with {@link #toBuilder()}.
 */
public final class CommunitySearchConfig {
    private final List<CommunitySearchMethod> searchMethods;
    private final CommunityReranker reranker;
    private final double simMinScore;
    private final double mmrLambda;
    private final int bfsMaxDepth;

    private CommunitySearchConfig(Builder b) {
        this.searchMethods = Collections.unmodifiableList(
                new ArrayList<>(Objects.requireNonNull(b.searchMethods, "searchMethods")));
        this.reranker = Objects.requireNonNull(b.reranker, "reranker");
        this.simMinScore = b.simMinScore;
        this.mmrLambda = b.mmrLambda;
        this.bfsMaxDepth = b.bfsMaxDepth;
    }

    /** A builder; {@link Builder#searchMethods} is required. */
    public static Builder builder() {
        return new Builder();
    }

    /** A config with these search methods and the defaults for everything else. */
    public static CommunitySearchConfig of(CommunitySearchMethod... searchMethods) {
        return builder().searchMethods(searchMethods).build();
    }

    /** A builder pre-filled with this config's values. */
    public Builder toBuilder() {
        return new Builder().searchMethods(searchMethods).reranker(reranker).simMinScore(simMinScore)
                .mmrLambda(mmrLambda).bfsMaxDepth(bfsMaxDepth);
    }

    /**
     * The search methods. Upstream always runs both full-text and vector search for communities, whatever this holds;
     * it only decides whether the query is embedded. Unmodifiable.
     */
    public List<CommunitySearchMethod> getSearchMethods() {
        return searchMethods;
    }

    /** The reranker; {@link CommunityReranker#RRF} by default. */
    public CommunityReranker getReranker() {
        return reranker;
    }

    /** Minimum cosine similarity for vector search. */
    public double getSimMinScore() {
        return simMinScore;
    }

    /** Relevance-versus-diversity weight for MMR: 1 is pure relevance. */
    public double getMmrLambda() {
        return mmrLambda;
    }

    /** The breadth-first search hop limit. */
    public int getBfsMaxDepth() {
        return bfsMaxDepth;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof CommunitySearchConfig)) {
            return false;
        }
        CommunitySearchConfig x = (CommunitySearchConfig) o;
        return searchMethods.equals(x.searchMethods) && reranker == x.reranker
                && Double.compare(simMinScore, x.simMinScore) == 0 && Double.compare(mmrLambda, x.mmrLambda) == 0
                && bfsMaxDepth == x.bfsMaxDepth;
    }

    @Override
    public int hashCode() {
        return Objects.hash(searchMethods, reranker, simMinScore, mmrLambda, bfsMaxDepth);
    }

    @Override
    public String toString() {
        return "CommunitySearchConfig{searchMethods=" + searchMethods + ", reranker=" + reranker + ", simMinScore="
                + simMinScore + ", mmrLambda=" + mmrLambda + ", bfsMaxDepth=" + bfsMaxDepth + "}";
    }

    /** Builds {@link CommunitySearchConfig}. */
    public static final class Builder {
        private List<CommunitySearchMethod> searchMethods;
        private CommunityReranker reranker = CommunityReranker.RRF;
        private double simMinScore = SearchDefaults.DEFAULT_MIN_SCORE;
        private double mmrLambda = SearchDefaults.DEFAULT_MMR_LAMBDA;
        private int bfsMaxDepth = SearchDefaults.MAX_SEARCH_DEPTH;

        public Builder searchMethods(List<CommunitySearchMethod> value) {
            this.searchMethods = value;
            return this;
        }

        public Builder searchMethods(CommunitySearchMethod... value) {
            this.searchMethods = java.util.Arrays.asList(value);
            return this;
        }

        public Builder reranker(CommunityReranker value) {
            this.reranker = value;
            return this;
        }

        public Builder simMinScore(double value) {
            this.simMinScore = value;
            return this;
        }

        public Builder mmrLambda(double value) {
            this.mmrLambda = value;
            return this;
        }

        public Builder bfsMaxDepth(int value) {
            this.bfsMaxDepth = value;
            return this;
        }

        /**
         * Builds the config.
         *
         * @throws NullPointerException the search methods or the reranker are not set
         */
        public CommunitySearchConfig build() {
            return new CommunitySearchConfig(this);
        }
    }
}
