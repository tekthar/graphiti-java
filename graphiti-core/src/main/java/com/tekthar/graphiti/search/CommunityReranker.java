// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/** How community results are reranked. {@link #getValue()} is upstream's string value, as used in trace attributes. */
public enum CommunityReranker {
    /** Reciprocal rank fusion. */
    RRF("reciprocal_rank_fusion"),

    /** Maximal marginal relevance. */
    MMR("mmr"),

    /** A cross-encoder scores each community name against the query. */
    CROSS_ENCODER("cross_encoder");

    private final String value;

    CommunityReranker(String value) {
        this.value = value;
    }

    /** Upstream's value, such as {@code reciprocal_rank_fusion}. */
    public String getValue() {
        return value;
    }
}
