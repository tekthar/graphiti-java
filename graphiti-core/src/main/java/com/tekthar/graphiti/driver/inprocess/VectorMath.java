// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemorySearchOperations.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.inprocess;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Cosine similarity and exact vector ranking, as the driver contract defines them. */
public final class VectorMath {
    private VectorMath() {
    }

    /**
     * The similarity score of the driver contract: Neo4j's {@code vector.similarity.cosine}, which is
     * {@code (1 + cosine) / 2}, in [0, 1]. Upstream's thresholds (such as {@code min_score} 0.6) are on this scale.
     *
     * @return the score, or {@code null} when the vectors cannot be compared (different or zero length, or a zero
     *     vector)
     */
    public static Double similarity(float[] a, float[] b) {
        Double c = cosine(a, b);
        return c == null ? null : (1 + c) / 2;
    }

    /** Cosine similarity, or {@code null} when the vectors cannot be compared. */
    public static Double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) {
            return null;
        }

        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < b.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }

        return normA == 0 || normB == 0 ? null : dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    /**
     * The items whose embedding scores strictly more than {@code minScore} against {@code searchVector}
     * ({@link #similarity}), best first (ties by id), at most {@code limit}. Items with no embedding never match.
     */
    public static <T> List<T> rankBySimilarity(Collection<? extends T> items,
            Function<? super T, float[]> embeddingOf, Function<? super T, String> uuidOf, float[] searchVector,
            double minScore, int limit) {
        Objects.requireNonNull(items, "items");
        Objects.requireNonNull(searchVector, "searchVector");
        if (limit <= 0) {
            return new ArrayList<>();
        }

        List<Bm25.Scored<T>> scored = new ArrayList<>();
        for (T item : items) {
            float[] embedding = embeddingOf.apply(item);
            Double score = embedding == null ? null : similarity(searchVector, embedding);
            if (score != null && score > minScore) {
                scored.add(new Bm25.Scored<>(item, uuidOf.apply(item), score));
            }
        }
        return Bm25.Scored.top(scored, limit);
    }
}
