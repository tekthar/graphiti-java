// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/embedder/client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.embedder;

import com.tekthar.graphiti.CancellationToken;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Turns text into embeddings. Implementations are blocking and thread-safe. */
public abstract class EmbedderClient {
    /** Embeds one text. */
    public abstract float[] create(String inputData, CancellationToken cancellationToken);

    /** Embeds one text, without cancellation. */
    public final float[] create(String inputData) {
        return create(inputData, CancellationToken.NONE);
    }

    /** Embeds several texts, in order. The default calls {@link #create} for each. */
    public List<float[]> createBatch(List<String> inputDataList, CancellationToken cancellationToken) {
        Objects.requireNonNull(inputDataList, "inputDataList");
        List<float[]> results = new ArrayList<>(inputDataList.size());
        for (String input : inputDataList) {
            results.add(create(input, cancellationToken));
        }
        return results;
    }

    /** Embeds several texts, in order, without cancellation. */
    public final List<float[]> createBatch(List<String> inputDataList) {
        return createBatch(inputDataList, CancellationToken.NONE);
    }
}
