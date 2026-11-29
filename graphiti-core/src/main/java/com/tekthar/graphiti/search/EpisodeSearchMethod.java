// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/** How episodes are found. {@link #getValue()} is upstream's string value, as used in trace attributes. */
public enum EpisodeSearchMethod {
    /** Full-text search. */
    BM25("bm25");

    private final String value;

    EpisodeSearchMethod(String value) {
        this.value = value;
    }

    /** Upstream's value, such as {@code bm25}. */
    public String getValue() {
        return value;
    }
}
