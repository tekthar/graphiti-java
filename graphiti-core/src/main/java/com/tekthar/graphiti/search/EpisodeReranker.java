// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/** How episode results are reranked. {@link #getValue()} is upstream's string value, as used in trace attributes. */
public enum EpisodeReranker {
    /** Reciprocal rank fusion. */
    RRF("reciprocal_rank_fusion"),

    /** A cross-encoder scores each episode's content against the query. */
    CROSS_ENCODER("cross_encoder");

    private final String value;

    EpisodeReranker(String value) {
        this.value = value;
    }

    /** Upstream's value, such as {@code reciprocal_rank_fusion}. */
    public String getValue() {
        return value;
    }
}
