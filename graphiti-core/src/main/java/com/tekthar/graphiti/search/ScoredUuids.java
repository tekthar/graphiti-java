// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: graphiti-net returns the (uuids, scores) tuples of graphiti_core/search/search_utils.py
// (Graphiti v0.31.2) as C# tuples.

package com.tekthar.graphiti.search;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** Ids ranked best first, with their scores (same length, same order): what the rerankers return. */
public final class ScoredUuids {
    private final List<String> uuids;
    private final List<Double> scores;

    public ScoredUuids(List<String> uuids, List<Double> scores) {
        this.uuids = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(uuids, "uuids")));
        this.scores = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(scores, "scores")));
    }

    static ScoredUuids empty() {
        return new ScoredUuids(Collections.<String>emptyList(), Collections.<Double>emptyList());
    }

    /** The ids, best first. */
    public List<String> getUuids() {
        return uuids;
    }

    /** The scores of {@link #getUuids()}. */
    public List<Double> getScores() {
        return scores;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ScoredUuids && ((ScoredUuids) o).uuids.equals(uuids)
                && ((ScoredUuids) o).scores.equals(scores);
    }

    @Override
    public int hashCode() {
        return uuids.hashCode() * 31 + scores.hashCode();
    }

    @Override
    public String toString() {
        return "ScoredUuids{uuids=" + uuids + ", scores=" + scores + "}";
    }
}
