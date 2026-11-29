// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Utils/ConcurrencyTests.cs.

package com.tekthar.graphiti.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

@SuppressWarnings("try") // Scopes are held, not referenced.
class ConcurrencyTest {
    @Test
    void semaphoreGatherKeepsOrderAndBoundsConcurrency() {
        Object gate = new Object();
        int[] inFlight = {0};
        int[] maxInFlight = {0};
        List<Supplier<Integer>> operations = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            int value = i;
            operations.add(() -> {
                synchronized (gate) {
                    inFlight[0]++;
                    maxInFlight[0] = Math.max(maxInFlight[0], inFlight[0]);
                }
                try {
                    Thread.sleep(10 - value);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                synchronized (gate) {
                    inFlight[0]--;
                }
                return value;
            });
        }

        List<Integer> results = Concurrency.semaphoreGather(operations, 3, null);

        assertEquals(IntStream.range(0, 10).boxed().collect(Collectors.toList()), results);
        assertTrue(maxInFlight[0] >= 1 && maxInFlight[0] <= 3, "max in flight " + maxInFlight[0]);
    }

    @Test
    void semaphoreGatherRethrowsAFailure() {
        List<Runnable> operations = List.of(() -> {
        }, () -> {
            throw new IllegalStateException();
        });

        assertThrows(IllegalStateException.class, () -> Concurrency.semaphoreGatherRun(operations, null, null));
    }

    @Test
    void semaphoreGatherCarriesTheCallContextToWorkers() {
        GraphitiCallContext context = GraphitiCallContext.builder("add_episode").groupId("g").build();
        List<Supplier<GraphitiCallContext>> operations = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            operations.add(GraphitiCallContext::current);
        }

        List<GraphitiCallContext> seen;
        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(context)) {
            seen = Concurrency.semaphoreGather(operations);
        }

        for (GraphitiCallContext current : seen) {
            assertSame(context, current);
        }
    }

    @Test
    void semaphoreGatherStopsWhenCancelled() {
        CancellationToken token = new CancellationToken();
        token.cancel();
        List<Supplier<Integer>> operations = List.of(() -> 1, () -> 2);

        assertThrows(CancellationException.class, () -> Concurrency.semaphoreGather(operations, 1, token));
    }

    @Test
    void defaultLimitMatchesUpstream() {
        assertEquals(20, Concurrency.DEFAULT_SEMAPHORE_LIMIT);
    }
}
