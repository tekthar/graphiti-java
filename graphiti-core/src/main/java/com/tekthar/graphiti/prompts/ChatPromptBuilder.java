// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/models.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import java.util.Map;

/**
 * Builds a prompt from a context. Contexts are maps keyed by the same snake_case keys upstream uses
 * ({@code episode_content}, {@code previous_episodes}, ...); see {@link PythonText} for how values render.
 */
@FunctionalInterface
public interface ChatPromptBuilder {
    /**
     * Builds the prompt.
     *
     * @param context the values the prompt is built from
     * @return the system and user text
     */
    ChatPrompt build(Map<String, Object> context);
}
