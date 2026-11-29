// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/** How communities are found. {@link #getValue()} is upstream's string value, as used in trace attributes. */
public enum CommunitySearchMethod {
    /** Vector search on the name embedding. */
    COSINE_SIMILARITY("cosine_similarity"),

    /** Full-text search. */
    BM25("bm25");

    private final String value;

    CommunitySearchMethod(String value) {
        this.value = value;
    }

    /** Upstream's value, such as {@code cosine_similarity}. */
    public String getValue() {
        return value;
    }
}
