// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.tekthar.graphiti.driver.inprocess.GraphRecords;
import com.tekthar.graphiti.driver.inprocess.GraphSource;
import com.tekthar.graphiti.driver.inprocess.InProcessGraph;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The records search runs on: a snapshot of the whole graph (every group, embeddings included), loaded from the tables
 * and kept until it is stale.
 *
 * <p>A snapshot is stale when this driver has written since it was loaded (a version counter, bumped after every write
 * transaction), or when it is older than the maximum age. The age limit is for writes this driver cannot see: other
 * nodes of a Data Center cluster, other driver instances, or direct table access. A maximum age of zero loads the
 * graph for every search and keeps nothing; {@code null} keeps a snapshot until this driver writes.
 *
 * <p>The whole graph is loaded, not just the groups searched, because full-text statistics cover every group (as
 * upstream's single Lucene index does) and breadth-first search crosses groups. One load runs at a time; searches
 * that find the snapshot stale wait for it. Thread-safe.
 */
final class SearchSnapshotCache implements GraphSource {
    private final Supplier<GraphRecords> loader;
    private final Long maxAgeNanos;
    private final LongSupplier nanoTime;
    private final AtomicLong version = new AtomicLong();
    private final AtomicLong loads = new AtomicLong();
    private final Object loadLock = new Object();
    private volatile Snapshot current;

    SearchSnapshotCache(Supplier<GraphRecords> loader, Duration maxAge, LongSupplier nanoTime) {
        this.loader = Objects.requireNonNull(loader, "loader");
        if (maxAge != null && maxAge.isNegative()) {
            throw new IllegalArgumentException("The search cache's maximum age cannot be negative.");
        }
        this.maxAgeNanos = maxAge == null ? null : saturatedNanos(maxAge);
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    @Override
    public <T> T read(List<String> groupIds, Function<InProcessGraph, T> reader) {
        return reader.apply(snapshot());
    }

    /** Marks the snapshot stale; the next search loads the graph again. */
    void invalidate() {
        version.incrementAndGet();
    }

    /** How many times the graph has been loaded. */
    long loadCount() {
        return loads.get();
    }

    private GraphRecords snapshot() {
        if (maxAgeNanos != null && maxAgeNanos == 0L) {
            loads.incrementAndGet();
            return loader.get();
        }
        Snapshot s = current;
        if (isFresh(s)) {
            return s.records;
        }
        synchronized (loadLock) {
            s = current;
            if (isFresh(s)) {
                return s.records;
            }
            // Read the version before loading: a write that lands during the load makes this snapshot stale.
            long loadingVersion = version.get();
            long loadedAt = nanoTime.getAsLong();
            GraphRecords records = loader.get();
            loads.incrementAndGet();
            current = new Snapshot(records, loadingVersion, loadedAt);
            return records;
        }
    }

    private boolean isFresh(Snapshot s) {
        if (s == null || s.version != version.get()) {
            return false;
        }
        return maxAgeNanos == null || nanoTime.getAsLong() - s.loadedAt < maxAgeNanos;
    }

    private static long saturatedNanos(Duration d) {
        try {
            return d.toNanos();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    private static final class Snapshot {
        final GraphRecords records;
        final long version;
        final long loadedAt;

        Snapshot(GraphRecords records, long version, long loadedAt) {
            this.records = records;
            this.version = version;
            this.loadedAt = loadedAt;
        }
    }
}
