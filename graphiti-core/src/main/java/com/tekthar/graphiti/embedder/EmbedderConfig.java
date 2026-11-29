// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/embedder/client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.embedder;

/** Embedder settings. */
public class EmbedderConfig {
    /** Upstream's default embedding size ({@code EMBEDDING_DIM}). */
    public static final int DEFAULT_EMBEDDING_DIM = 1024;

    private final int embeddingDim;

    public EmbedderConfig() {
        this(DEFAULT_EMBEDDING_DIM);
    }

    public EmbedderConfig(int embeddingDim) {
        this.embeddingDim = embeddingDim;
    }

    /** The number of dimensions embeddings are cut to. Must match the storage schema. */
    public int getEmbeddingDim() {
        return embeddingDim;
    }
}
