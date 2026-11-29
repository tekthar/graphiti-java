// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Graphiti/GraphitiFakes.cs (HashEmbedder).

package com.tekthar.graphiti;

import com.tekthar.graphiti.embedder.EmbedderClient;
import java.util.ArrayList;
import java.util.List;

/** A deterministic embedder: a small vector derived from the text. Records the ambient context of each call. */
final class HashEmbedder extends EmbedderClient {
    private int calls;
    private final List<GraphitiCallContext> contexts = new ArrayList<>();

    static float[] vector(String inputData) {
        float[] vector = new float[8];
        for (int i = 0; i < inputData.length(); i++) {
            vector[i % 8] += inputData.charAt(i) % 31;
        }
        vector[0] += 1;
        float sum = 0;
        for (float v : vector) {
            sum += v * v;
        }
        float norm = (float) Math.sqrt(sum);
        for (int i = 0; i < vector.length; i++) {
            vector[i] = vector[i] / norm;
        }
        return vector;
    }

    @Override
    public synchronized float[] create(String inputData, CancellationToken cancellationToken) {
        calls++;
        contexts.add(GraphitiCallContext.current());
        return vector(inputData);
    }

    synchronized int calls() {
        return calls;
    }

    synchronized List<GraphitiCallContext> contexts() {
        return new ArrayList<>(contexts);
    }
}
