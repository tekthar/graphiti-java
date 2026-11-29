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
 * Settings for searching entities. Immutable; build one with {@link #builder()} or derive one with {@link #toBuilder()}.
 */
public final class NodeSearchConfig {
    private final List<NodeSearchMethod> searchMethods;
    private final NodeReranker reranker;
    private final double simMinScore;
    private final double mmrLambda;
    private final int bfsMaxDepth;

    private NodeSearchConfig(Builder b) {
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
    public static NodeSearchConfig of(NodeSearchMethod... searchMethods) {
        return builder().searchMethods(searchMethods).build();
    }

    /** A builder pre-filled with this config's values. */
    public Builder toBuilder() {
        return new Builder().searchMethods(searchMethods).reranker(reranker).simMinScore(simMinScore)
                .mmrLambda(mmrLambda).bfsMaxDepth(bfsMaxDepth);
    }

    /** The search methods to run; their results are fused by the reranker. Unmodifiable. */
    public List<NodeSearchMethod> getSearchMethods() {
        return searchMethods;
    }

    /** The reranker; {@link NodeReranker#RRF} by default. */
    public NodeReranker getReranker() {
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
        if (!(o instanceof NodeSearchConfig)) {
            return false;
        }
        NodeSearchConfig x = (NodeSearchConfig) o;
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
        return "NodeSearchConfig{searchMethods=" + searchMethods + ", reranker=" + reranker + ", simMinScore="
                + simMinScore + ", mmrLambda=" + mmrLambda + ", bfsMaxDepth=" + bfsMaxDepth + "}";
    }

    /** Builds {@link NodeSearchConfig}. */
    public static final class Builder {
        private List<NodeSearchMethod> searchMethods;
        private NodeReranker reranker = NodeReranker.RRF;
        private double simMinScore = SearchDefaults.DEFAULT_MIN_SCORE;
        private double mmrLambda = SearchDefaults.DEFAULT_MMR_LAMBDA;
        private int bfsMaxDepth = SearchDefaults.MAX_SEARCH_DEPTH;

        public Builder searchMethods(List<NodeSearchMethod> value) {
            this.searchMethods = value;
            return this;
        }

        public Builder searchMethods(NodeSearchMethod... value) {
            this.searchMethods = java.util.Arrays.asList(value);
            return this;
        }

        public Builder reranker(NodeReranker value) {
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
        public NodeSearchConfig build() {
            return new NodeSearchConfig(this);
        }
    }
}
