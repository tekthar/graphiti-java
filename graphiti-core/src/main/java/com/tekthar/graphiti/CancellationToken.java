// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: Java has no standard cancellation token.

package com.tekthar.graphiti;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Cooperative cancellation, as .NET's {@code CancellationToken}. Long operations check it between steps and before
 * model calls; HTTP clients abort their request when it fires. Cancelling the {@link java.util.concurrent.CompletableFuture}
 * a {@link Graphiti} method returns also cancels the token it runs with.
 */
public class CancellationToken {
    /** A token that is never cancelled. */
    public static final CancellationToken NONE = new CancellationToken() {
        @Override
        public void cancel() {
            throw new UnsupportedOperationException("CancellationToken.NONE cannot be cancelled");
        }
    };

    private volatile boolean cancelled;
    private final CopyOnWriteArrayList<Runnable> callbacks = new CopyOnWriteArrayList<>();

    /** Requests cancellation and runs the registered callbacks once. */
    public void cancel() {
        if (cancelled) {
            return;
        }
        cancelled = true;
        for (Runnable callback : callbacks) {
            try {
                callback.run();
            } catch (RuntimeException ignored) {
                // A failing callback must not stop the others.
            }
        }
        callbacks.clear();
    }

    /** Whether cancellation was requested. */
    public boolean isCancellationRequested() {
        return cancelled;
    }

    /**
     * Throws {@link CancellationException} if cancellation was requested.
     *
     * @throws CancellationException the token is cancelled
     */
    public void throwIfCancellationRequested() {
        if (cancelled) {
            throw new CancellationException("The operation was cancelled.");
        }
    }

    /** Runs {@code callback} when the token is cancelled, or now if it already is. */
    public void onCancel(Runnable callback) {
        if (cancelled) {
            callback.run();
            return;
        }
        callbacks.add(callback);
        if (cancelled && callbacks.remove(callback)) {
            callback.run();
        }
    }

    /** {@code token}, or {@link #NONE} when it is {@code null}. */
    public static CancellationToken orNone(CancellationToken token) {
        return token == null ? NONE : token;
    }
}
