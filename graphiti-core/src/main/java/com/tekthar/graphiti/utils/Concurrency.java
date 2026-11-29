// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/helpers.py semaphore_gather (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.utils;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Bounded concurrency, as upstream's {@code semaphore_gather}.
 *
 * <p>Operations run on the fan-out executor: by default a cached pool of daemon threads named
 * {@code graphiti-worker-N}. A host that manages its own threads (an application server, a Jira or Confluence plugin)
 * can replace it with {@link #setExecutor}. The executor must not be bounded below the nesting depth of fan-outs
 * times the semaphore limit, or nested fan-outs can deadlock; an unbounded (cached) pool is safest.
 *
 * <p>The caller's {@link GraphitiCallContext} is carried to each worker thread.
 */
public final class Concurrency {
    /** Upstream {@code DEFAULT_SEMAPHORE_LIMIT}. */
    public static final int DEFAULT_SEMAPHORE_LIMIT = 20;

    private static final int SEMAPHORE_LIMIT = readSemaphoreLimit();
    private static final ExecutorService DEFAULT_EXECUTOR = Executors.newCachedThreadPool(new WorkerThreadFactory());
    private static volatile Executor executor = DEFAULT_EXECUTOR;

    private Concurrency() {
    }

    /**
     * The default limit: the {@code SEMAPHORE_LIMIT} environment variable if it holds a positive integer, otherwise
     * {@link #DEFAULT_SEMAPHORE_LIMIT}. Upstream reads the same variable.
     */
    public static int semaphoreLimit() {
        return SEMAPHORE_LIMIT;
    }

    /** The executor fan-out operations run on. */
    public static Executor getExecutor() {
        return executor;
    }

    /** Replaces the fan-out executor; {@code null} restores the default cached pool. */
    public static void setExecutor(Executor value) {
        executor = value == null ? DEFAULT_EXECUTOR : value;
    }

    /**
     * Runs the operations with at most {@code maxCoroutines} in flight and returns their results in order. Each
     * operation starts only when a slot is free. As {@code asyncio.gather}, the first failure is rethrown once every
     * started operation has finished.
     *
     * @param operations the operations to run
     * @param maxCoroutines the limit; {@code null} or 0 uses {@link #semaphoreLimit()}
     * @param cancellationToken stops starting new operations; a {@link CancellationException} is thrown once the
     *     running ones finish
     * @return the results, in the order of {@code operations}
     */
    public static <T> List<T> semaphoreGather(List<? extends Supplier<? extends T>> operations, Integer maxCoroutines,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(operations, "operations");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        int n = operations.size();
        List<T> results = new ArrayList<>(n);
        if (n == 0) {
            return results;
        }
        if (n == 1) {
            // No fan-out needed: run inline, which also keeps stack traces simple.
            token.throwIfCancellationRequested();
            results.add(operations.get(0).get());
            return results;
        }
        Semaphore semaphore = new Semaphore(limit(maxCoroutines));
        GraphitiCallContext context = GraphitiCallContext.current();
        List<Future<T>> futures = new ArrayList<>(n);
        boolean cancelled = false;
        try {
            for (Supplier<? extends T> operation : operations) {
                if (token.isCancellationRequested()) {
                    cancelled = true;
                    break;
                }
                semaphore.acquire();
                FutureTask<T> task = new FutureTask<>(() -> {
                    GraphitiCallContext.Scope scope = GraphitiCallContext.restore(context);
                    try {
                        return operation.get();
                    } finally {
                        scope.close();
                        semaphore.release();
                    }
                });
                futures.add(task);
                try {
                    executor.execute(task);
                } catch (RuntimeException e) {
                    semaphore.release();
                    throw e;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            cancelled = true;
        }
        Throwable firstFailure = null;
        for (Future<T> future : futures) {
            try {
                results.add(awaitUninterruptibly(future));
            } catch (ExecutionException e) {
                if (firstFailure == null) {
                    firstFailure = e.getCause();
                }
                results.add(null);
            }
        }
        if (firstFailure != null) {
            throw rethrow(firstFailure);
        }
        if (cancelled) {
            throw new CancellationException("The operation was cancelled.");
        }
        return results;
    }

    /** {@link #semaphoreGather(List, Integer, CancellationToken)} with the default limit and no cancellation. */
    public static <T> List<T> semaphoreGather(List<? extends Supplier<? extends T>> operations) {
        return semaphoreGather(operations, null, null);
    }

    /** Runs operations that return nothing, with at most {@code maxCoroutines} in flight. */
    public static void semaphoreGatherRun(List<? extends Runnable> operations, Integer maxCoroutines,
            CancellationToken cancellationToken) {
        List<Supplier<Boolean>> suppliers = new ArrayList<>(operations.size());
        for (Runnable operation : operations) {
            suppliers.add(() -> {
                operation.run();
                return Boolean.TRUE;
            });
        }
        semaphoreGather(suppliers, maxCoroutines, cancellationToken);
    }

    private static <T> T awaitUninterruptibly(Future<T> future) throws ExecutionException {
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    return future.get();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Rethrows unchecked failures as they are; wraps checked ones. */
    static RuntimeException rethrow(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        throw new java.util.concurrent.CompletionException(failure);
    }

    private static int limit(Integer maxCoroutines) {
        return maxCoroutines != null && maxCoroutines != 0 ? maxCoroutines : SEMAPHORE_LIMIT;
    }

    private static int readSemaphoreLimit() {
        String value = System.getenv("SEMAPHORE_LIMIT");
        if (value != null) {
            try {
                int limit = Integer.parseInt(value.trim());
                if (limit > 0) {
                    return limit;
                }
            } catch (NumberFormatException ignored) {
                // Fall through to the default, as upstream.
            }
        }
        return DEFAULT_SEMAPHORE_LIMIT;
    }

    private static final class WorkerThreadFactory implements ThreadFactory {
        private final AtomicInteger count = new AtomicInteger();

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "graphiti-worker-" + count.incrementAndGet());
            t.setDaemon(true);
            return t;
        }
    }
}
