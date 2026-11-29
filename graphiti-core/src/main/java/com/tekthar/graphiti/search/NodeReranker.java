// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/** How entity results are reranked. {@link #getValue()} is upstream's string value, as used in trace attributes. */
public enum NodeReranker {
    /** Reciprocal rank fusion of the search methods' rankings. */
    RRF("reciprocal_rank_fusion"),

    /** Entities next to the centre node first. */
    NODE_DISTANCE("node_distance"),

    /** Entities mentioned by the most episodes first. */
    EPISODE_MENTIONS("episode_mentions"),

    /** Maximal marginal relevance. */
    MMR("mmr"),

    /** A cross-encoder scores each entity name against the query. */
    CROSS_ENCODER("cross_encoder");

    private final String value;

    NodeReranker(String value) {
        this.value = value;
    }

    /** Upstream's value, such as {@code reciprocal_rank_fusion}. */
    public String getValue() {
        return value;
    }
}
