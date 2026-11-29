// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/token_tracker.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

/** How {@link TokenUsageTracker#formatSummary} orders its rows. */
public enum TokenUsageSortBy {
    /** Most total tokens first. */
    TOTAL_TOKENS,
    /** Most input tokens first. */
    INPUT_TOKENS,
    /** Most output tokens first. */
    OUTPUT_TOKENS,
    /** Most calls first. */
    CALL_COUNT,
    /** Prompt name, A to Z. */
    PROMPT_NAME
}
