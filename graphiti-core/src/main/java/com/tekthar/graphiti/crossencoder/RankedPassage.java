// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/cross_encoder/client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.crossencoder;

import java.util.Objects;

/** A passage and its relevance score. */
public final class RankedPassage {
    private final String passage;
    private final double score;

    public RankedPassage(String passage, double score) {
        this.passage = Objects.requireNonNull(passage, "passage");
        this.score = score;
    }

    /** The passage text. */
    public String getPassage() {
        return passage;
    }

    /** Relevance to the query; higher is more relevant. */
    public double getScore() {
        return score;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof RankedPassage && ((RankedPassage) o).passage.equals(passage)
                && Double.compare(((RankedPassage) o).score, score) == 0;
    }

    @Override
    public int hashCode() {
        return passage.hashCode() * 31 + Double.hashCode(score);
    }

    @Override
    public String toString() {
        return "RankedPassage{passage=" + passage + ", score=" + score + "}";
    }
}
