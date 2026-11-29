// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: graphiti-net returns the (results, scores) tuples of graphiti_core/search/search.py
// (Graphiti v0.31.2) as C# tuples.

package com.tekthar.graphiti.search;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * One scope's search results, best first, with the reranker's scores: what {@link SearchEngine#edgeSearch} and its
 * siblings return. As upstream, the scores are cut to the same limit but do not line up with the results one to one
 * for every reranker.
 *
 * @param <T> the record type
 */
public final class ScoredResults<T> {
    private final List<T> items;
    private final List<Double> scores;

    public ScoredResults(List<T> items, List<Double> scores) {
        this.items = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(items, "items")));
        this.scores = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(scores, "scores")));
    }

    static <T> ScoredResults<T> empty() {
        return new ScoredResults<>(Collections.<T>emptyList(), Collections.<Double>emptyList());
    }

    /** The results, best first. */
    public List<T> getItems() {
        return items;
    }

    /** The reranker's scores. */
    public List<Double> getScores() {
        return scores;
    }

    @Override
    public String toString() {
        return "ScoredResults{items=" + items + ", scores=" + scores + "}";
    }
}
