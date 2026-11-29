// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's CrossEncoder/RerankConcurrency.cs (a graphiti-net addition).

package com.tekthar.graphiti.crossencoder;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.utils.Concurrency;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/** Runs one LLM call per passage with bounded concurrency, like upstream's {@code semaphore_gather}. */
public final class RerankConcurrency {
    /** Upstream's {@code DEFAULT_SEMAPHORE_LIMIT}. */
    public static final int DEFAULT_LIMIT = 20;

    private RerankConcurrency() {
    }

    /**
     * Calls {@code call} for each item with at most {@code limit} in flight and returns the results in order. The
     * first failure is rethrown once the started calls finish.
     */
    public static <I, R> List<R> gather(List<I> items, int limit, BiFunction<I, CancellationToken, R> call,
            CancellationToken cancellationToken) {
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        List<Supplier<R>> operations = new ArrayList<>(items.size());
        for (I item : items) {
            operations.add(() -> call.apply(item, token));
        }
        return Concurrency.semaphoreGather(operations, Math.max(1, limit), token);
    }
}
