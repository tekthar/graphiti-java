// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's GroupLock.cs (InProcessGroupLock).

package com.tekthar.graphiti;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * An in-process {@link GroupLock}: one fair mutex per group id. Entries are removed when no one holds or waits for
 * them, so the lock does not grow with the number of groups.
 */
public final class InProcessGroupLock implements GroupLock {
    /**
     * The lock every {@link Graphiti} instance in the JVM uses by default, so separate instances over one database also
     * take turns.
     */
    public static final InProcessGroupLock SHARED = new InProcessGroupLock();

    // How often a waiter checks its cancellation token.
    private static final long POLL_MILLIS = 20;

    private final Object lock = new Object();
    private final Map<String, Entry> entries = new HashMap<>();

    @Override
    public Handle acquire(String groupId, CancellationToken cancellationToken) {
        Objects.requireNonNull(groupId, "groupId");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        Entry entry;
        synchronized (lock) {
            entry = entries.computeIfAbsent(groupId, key -> new Entry());
            entry.references++;
        }

        boolean acquired = false;
        try {
            while (!acquired) {
                token.throwIfCancellationRequested();
                try {
                    acquired = entry.semaphore.tryAcquire(POLL_MILLIS, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException("Interrupted while waiting for the lock of group '" + groupId
                            + "'.");
                }
            }
        } finally {
            if (!acquired) {
                release(groupId, entry, false);
            }
        }

        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) {
                release(groupId, entry, true);
            }
        };
    }

    private void release(String groupId, Entry entry, boolean held) {
        if (held) {
            entry.semaphore.release();
        }
        synchronized (lock) {
            entry.references--;
            if (entry.references == 0) {
                entries.remove(groupId);
            }
        }
    }

    /** The number of groups held or waited for; for tests. */
    int activeGroups() {
        synchronized (lock) {
            return entries.size();
        }
    }

    private static final class Entry {
        final Semaphore semaphore = new Semaphore(1, true);
        int references;
    }
}
