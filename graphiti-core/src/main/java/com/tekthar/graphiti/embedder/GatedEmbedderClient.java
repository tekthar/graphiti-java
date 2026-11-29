// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's ModelCallGate.cs (a graphiti-net addition; internal there).

package com.tekthar.graphiti.embedder;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallKind;
import java.util.List;
import java.util.Objects;

/**
 * Asks the call context's model-call gate before each embedding call, then delegates. {@code Graphiti} wraps its
 * embedder in one when a gate is configured; a refusal throws {@link com.tekthar.graphiti.ModelCallRefusedException}.
 */
public final class GatedEmbedderClient extends EmbedderClient {
    private final EmbedderClient inner;

    public GatedEmbedderClient(EmbedderClient inner) {
        this.inner = Objects.requireNonNull(inner, "inner");
    }

    /** The wrapped embedder. */
    public EmbedderClient getInner() {
        return inner;
    }

    @Override
    public float[] create(String inputData, CancellationToken cancellationToken) {
        GraphitiCallContext.ensureAllowed(ModelCallKind.EMBEDDING, null, cancellationToken);
        return inner.create(inputData, cancellationToken);
    }

    @Override
    public List<float[]> createBatch(List<String> inputDataList, CancellationToken cancellationToken) {
        GraphitiCallContext.ensureAllowed(ModelCallKind.EMBEDDING, null, cancellationToken);
        return inner.createBatch(inputDataList, cancellationToken);
    }
}
