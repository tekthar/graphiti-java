// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/cross_encoder/client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.crossencoder;

import com.tekthar.graphiti.CancellationToken;
import java.util.List;

/** Reranks passages by relevance to a query. Implementations are blocking and thread-safe. */
public abstract class CrossEncoderClient {
    /** Scores each passage against the query and returns them most relevant first. */
    public abstract List<RankedPassage> rank(String query, List<String> passages, CancellationToken cancellationToken);

    /** {@link #rank(String, List, CancellationToken)} without cancellation. */
    public final List<RankedPassage> rank(String query, List<String> passages) {
        return rank(query, passages, CancellationToken.NONE);
    }
}
