// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/openai_generic_client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

/** How {@link OpenAIGenericClient} asks for structured output. */
public enum StructuredOutputMode {
    /** Native {@code json_schema} response format (constrained decoding where the server supports it). */
    JSON_SCHEMA,
    /**
     * {@code json_object} response format, with the schema written into the prompt. For servers without
     * {@code json_schema} support, such as DeepSeek.
     */
    JSON_OBJECT
}
