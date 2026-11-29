// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_filters.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/** Constants shared by search and ingestion. Values match upstream. */
public final class SearchDefaults {
    /** Upstream {@code DEFAULT_MIN_SCORE}: minimum cosine similarity for vector search. */
    public static final double DEFAULT_MIN_SCORE = 0.6;
    /** Upstream {@code DEFAULT_MMR_LAMBDA}. */
    public static final double DEFAULT_MMR_LAMBDA = 0.5;
    /** Upstream {@code MAX_SEARCH_DEPTH}: the breadth-first search hop cap. */
    public static final int MAX_SEARCH_DEPTH = 3;
    /** Upstream {@code RELEVANT_SCHEMA_LIMIT}. */
    public static final int RELEVANT_SCHEMA_LIMIT = 10;
    /** Upstream {@code DEFAULT_SEARCH_LIMIT}. */
    public static final int DEFAULT_SEARCH_LIMIT = 10;

    private SearchDefaults() {
    }
}
