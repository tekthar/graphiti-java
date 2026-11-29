// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/names.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import java.util.List;

/** The prompt groups (upstream {@code PromptGroup}). */
public final class PromptGroupNames {
    /** {@code extract_nodes}: entity extraction and entity summaries. */
    public static final String EXTRACT_NODES = "extract_nodes";
    /** {@code dedupe_nodes}: entity resolution. */
    public static final String DEDUPE_NODES = "dedupe_nodes";
    /** {@code extract_edges}: fact extraction, fact attributes and timestamps. */
    public static final String EXTRACT_EDGES = "extract_edges";
    /** {@code extract_nodes_and_edges}: combined entity and fact extraction. */
    public static final String EXTRACT_NODES_AND_EDGES = "extract_nodes_and_edges";
    /** {@code dedupe_edges}: fact resolution and invalidation. */
    public static final String DEDUPE_EDGES = "dedupe_edges";
    /** {@code summarize_nodes}: summaries of entities and communities. */
    public static final String SUMMARIZE_NODES = "summarize_nodes";
    /** {@code summarize_sagas}: saga summaries. */
    public static final String SUMMARIZE_SAGAS = "summarize_sagas";
    /** {@code eval}: evaluation prompts. */
    public static final String EVAL = "eval";

    /** Every group, in upstream order. */
    public static final List<String> ALL = List.of(EXTRACT_NODES, DEDUPE_NODES, EXTRACT_EDGES,
            EXTRACT_NODES_AND_EDGES, DEDUPE_EDGES, SUMMARIZE_NODES, SUMMARIZE_SAGAS, EVAL);

    private PromptGroupNames() {
    }
}
