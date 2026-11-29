// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.embedder.EmbedderClient;
import java.util.Objects;

/** Helpers around the provider clients. */
public final class LLMUtils {
    private LLMUtils() {
    }

    /** Embeds one text, with newlines replaced by spaces first, as upstream's {@code generate_embedding} does. */
    public static float[] generateEmbedding(EmbedderClient embedder, String text, CancellationToken cancellationToken) {
        Objects.requireNonNull(embedder, "embedder");
        Objects.requireNonNull(text, "text");
        return embedder.create(text.replace('\n', ' '), cancellationToken);
    }

    /** {@link #generateEmbedding(EmbedderClient, String, CancellationToken)} without cancellation. */
    public static float[] generateEmbedding(EmbedderClient embedder, String text) {
        return generateEmbedding(embedder, text, CancellationToken.NONE);
    }
}
