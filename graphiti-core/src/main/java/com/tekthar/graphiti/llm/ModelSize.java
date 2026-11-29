// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

/** Which of the configured models a prompt runs on. */
public enum ModelSize {
    /** The small model ({@link LLMConfig#getSmallModel()}), for simpler prompts. */
    SMALL,
    /** The main model ({@link LLMConfig#getModel()}). */
    MEDIUM
}
