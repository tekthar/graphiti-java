// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's ModelCallGate.cs (a graphiti-net addition).

package com.tekthar.graphiti;

/** The kind of model call a {@link ModelCallGate} is asked about. */
public enum ModelCallKind {
    /** An LLM completion. */
    LLM,
    /** An embedding. */
    EMBEDDING,
    /** A cross-encoder rerank. */
    RERANK;

    /** The name graphiti-net prints: {@code Llm}, {@code Embedding} or {@code Rerank}. */
    public String displayName() {
        switch (this) {
            case LLM:
                return "Llm";
            case EMBEDDING:
                return "Embedding";
            default:
                return "Rerank";
        }
    }
}
