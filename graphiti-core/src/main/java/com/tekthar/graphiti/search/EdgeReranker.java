// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/** How fact results are reranked. {@link #getValue()} is upstream's string value, as used in trace attributes. */
public enum EdgeReranker {
    /** Reciprocal rank fusion of the search methods' rankings. */
    RRF("reciprocal_rank_fusion"),

    /** Facts whose source entity is next to the centre node first. */
    NODE_DISTANCE("node_distance"),

    /** Facts stated by the most episodes first. */
    EPISODE_MENTIONS("episode_mentions"),

    /** Maximal marginal relevance. */
    MMR("mmr"),

    /** A cross-encoder scores each fact against the query. */
    CROSS_ENCODER("cross_encoder");

    private final String value;

    EdgeReranker(String value) {
        this.value = value;
    }

    /** Upstream's value, such as {@code reciprocal_rank_fusion}. */
    public String getValue() {
        return value;
    }
}
