// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: graphiti-net's public methods return Tasks; graphiti-java's return CompletableFutures
// whose blocking bodies run on an executor.

package com.tekthar.graphiti.utils;

import com.tekthar.graphiti.CancellationToken;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Runs a blocking operation on an executor and exposes it as a {@link CompletableFuture}, the shape of every public
 * {@code Graphiti} method.
 *
 * <ul>
 * <li>The operation gets its own {@link CancellationToken}. Cancelling the returned future cancels it, and so does
 * cancelling the caller's token, if one is given; the operation stops at its next check.</li>
 * <li>The future completes with the operation's result, or exceptionally with the exception the operation threw (a
 * {@link CompletionException} or {@link ExecutionException} thrown inside is unwrapped to its cause). Nothing is
 * thrown synchronously: argument checks inside the operation surface through the future too, and so does an executor
 * that rejects the task.</li>
 * </ul>
 */
public final class Futures {
    private Futures() {
    }

    /**
     * Runs {@code operation} on {@code executor}.
     *
     * @param executor where the operation runs
     * @param callerToken the caller's token, or {@code null}; cancelling it cancels the operation
     * @param operation the blocking operation; it receives the token to check
     * @param <T> the result type
     * @return the operation's future
     */
    public static <T> CompletableFuture<T> supply(Executor executor, CancellationToken callerToken,
            Function<CancellationToken, T> operation) {
        Objects.requireNonNull(executor, "executor");
        Objects.requireNonNull(operation, "operation");
        CancellationToken token = new CancellationToken();
        CancellableFuture<T> future = new CancellableFuture<>(token);
        if (callerToken != null && callerToken != CancellationToken.NONE) {
            // The registration lives as long as the caller's token; it only cancels this operation's token.
            callerToken.onCancel(() -> future.cancel(false));
        }
        if (future.isDone()) {
            return future;
        }
        try {
            executor.execute(() -> {
                if (future.isDone()) {
                    return;
                }
                try {
                    future.complete(operation.apply(token));
                } catch (Throwable t) {
                    future.completeExceptionally(unwrap(t));
                }
            });
        } catch (RuntimeException e) {
            future.completeExceptionally(e);
        }
        return future;
    }

    /** As {@link #supply}, for an operation with no result. */
    public static CompletableFuture<Void> run(Executor executor, CancellationToken callerToken,
            Consumer<CancellationToken> operation) {
        Objects.requireNonNull(operation, "operation");
        return supply(executor, callerToken, token -> {
            operation.accept(token);
            return null;
        });
    }

    /** The original exception behind {@link CompletionException} and {@link ExecutionException} wrappers. */
    public static Throwable unwrap(Throwable t) {
        Throwable current = t;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    /** A future whose cancellation also cancels the operation's token. */
    private static final class CancellableFuture<T> extends CompletableFuture<T> {
        private final CancellationToken token;

        CancellableFuture(CancellationToken token) {
            this.token = token;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            boolean cancelled = super.cancel(mayInterruptIfRunning);
            token.cancel();
            return cancelled;
        }

        @Override
        public boolean completeExceptionally(Throwable ex) {
            boolean completed = super.completeExceptionally(ex);
            if (completed && ex instanceof java.util.concurrent.CancellationException) {
                token.cancel();
            }
            return completed;
        }
    }
}
