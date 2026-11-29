// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's ModelCallGate.cs (a graphiti-net addition; internal there).

package com.tekthar.graphiti.crossencoder;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallKind;
import java.util.List;
import java.util.Objects;

/**
 * Asks the call context's model-call gate before each rerank call, then delegates. {@code Graphiti} wraps its
 * cross-encoder in one when a gate is configured; a refusal throws
 * {@link com.tekthar.graphiti.ModelCallRefusedException}.
 */
public final class GatedCrossEncoderClient extends CrossEncoderClient {
    private final CrossEncoderClient inner;

    public GatedCrossEncoderClient(CrossEncoderClient inner) {
        this.inner = Objects.requireNonNull(inner, "inner");
    }

    /** The wrapped cross-encoder. */
    public CrossEncoderClient getInner() {
        return inner;
    }

    @Override
    public List<RankedPassage> rank(String query, List<String> passages, CancellationToken cancellationToken) {
        GraphitiCallContext.ensureAllowed(ModelCallKind.RERANK, null, cancellationToken);
        return inner.rank(query, passages, cancellationToken);
    }
}
