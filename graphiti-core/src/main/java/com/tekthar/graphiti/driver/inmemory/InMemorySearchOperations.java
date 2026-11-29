// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemorySearchOperations.cs (no upstream
// counterpart). The search itself lives in com.tekthar.graphiti.driver.inprocess.

package com.tekthar.graphiti.driver.inmemory;

import com.tekthar.graphiti.driver.inprocess.GraphSource;
import com.tekthar.graphiti.driver.inprocess.InProcessGraph;
import com.tekthar.graphiti.driver.inprocess.InProcessSearchOperations;
import java.util.List;
import java.util.function.Function;

/** Search over the in-memory graph: the in-process search, run under the store's lock. */
final class InMemorySearchOperations extends InProcessSearchOperations {
    InMemorySearchOperations(InMemoryStore store) {
        super(new LockedSource(store));
    }

    private static final class LockedSource implements GraphSource {
        private final InMemoryStore store;

        LockedSource(InMemoryStore store) {
            this.store = store;
        }

        @Override
        public <T> T read(List<String> groupIds, Function<InProcessGraph, T> reader) {
            synchronized (store.gate) {
                return reader.apply(store);
            }
        }
    }
}
