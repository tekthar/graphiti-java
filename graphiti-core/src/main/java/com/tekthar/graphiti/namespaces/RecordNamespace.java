// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/namespaces/nodes.py and graphiti_core/namespaces/edges.py (Graphiti v0.31.2), by way of
// graphiti-net.

package com.tekthar.graphiti.namespaces;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.RecordOperations;
import com.tekthar.graphiti.utils.Futures;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Storage operations for one record type, bound to a driver: the shape of upstream's per-type namespaces
 * ({@code graphiti.nodes.entity}, {@code graphiti.edges.entity} and so on). As every public {@code Graphiti}
 * operation, each method runs on the {@code Graphiti} instance's executor and returns a {@link CompletableFuture};
 * cancelling the future, or the optional {@link CancellationToken}, stops a save before it embeds.
 *
 * <p>Upstream's {@code tx} (transaction) and {@code batch_size} parameters are not ported: drivers decide how to batch
 * and transact.
 *
 * @param <T> the record type
 */
public abstract class RecordNamespace<T> {
    private final RecordOperations<T> ops;
    private final Executor executor;

    RecordNamespace(RecordOperations<T> ops, Executor executor) {
        this.ops = Objects.requireNonNull(ops, "ops");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    /** Saves the record (upstream {@code save}) and returns it. */
    public final CompletableFuture<T> save(T item) {
        return save(item, null);
    }

    /** Saves the record (upstream {@code save}) and returns it. */
    public final CompletableFuture<T> save(T item, CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> {
            Objects.requireNonNull(item, "item");
            prepareSave(item, token);
            token.throwIfCancellationRequested();
            ops.save(item);
            return item;
        });
    }

    /** Saves the records as they are (upstream {@code save_bulk}); no embeddings are generated. */
    public final CompletableFuture<Void> saveBulk(List<T> items) {
        return saveBulk(items, null);
    }

    /** Saves the records as they are (upstream {@code save_bulk}); no embeddings are generated. */
    public final CompletableFuture<Void> saveBulk(List<T> items, CancellationToken cancellationToken) {
        return run(cancellationToken, token -> ops.saveBulk(Objects.requireNonNull(items, "items")));
    }

    /** Deletes the record (upstream {@code delete}). Deleting a node also deletes the edges that touch it. */
    public final CompletableFuture<Void> delete(T item) {
        return delete(item, null);
    }

    /** Deletes the record (upstream {@code delete}). Deleting a node also deletes the edges that touch it. */
    public final CompletableFuture<Void> delete(T item, CancellationToken cancellationToken) {
        return run(cancellationToken, token -> ops.delete(Objects.requireNonNull(item, "item")));
    }

    /** Deletes the records with these ids (upstream {@code delete_by_uuids}). */
    public final CompletableFuture<Void> deleteByUuids(List<String> uuids) {
        return deleteByUuids(uuids, null);
    }

    /** Deletes the records with these ids (upstream {@code delete_by_uuids}). */
    public final CompletableFuture<Void> deleteByUuids(List<String> uuids, CancellationToken cancellationToken) {
        return run(cancellationToken, token -> ops.deleteByUuids(Objects.requireNonNull(uuids, "uuids")));
    }

    /**
     * Gets one record (upstream {@code get_by_uuid}). The future fails with
     * {@link com.tekthar.graphiti.NodeNotFoundException} or {@link com.tekthar.graphiti.EdgeNotFoundException} when
     * no record has the id.
     */
    public final CompletableFuture<T> getByUuid(String uuid) {
        return getByUuid(uuid, null);
    }

    /** Gets one record (upstream {@code get_by_uuid}). */
    public final CompletableFuture<T> getByUuid(String uuid, CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> ops.getByUuid(Objects.requireNonNull(uuid, "uuid")));
    }

    /** Gets the records that exist among these ids (upstream {@code get_by_uuids}). */
    public final CompletableFuture<List<T>> getByUuids(List<String> uuids) {
        return getByUuids(uuids, null);
    }

    /** Gets the records that exist among these ids (upstream {@code get_by_uuids}). */
    public final CompletableFuture<List<T>> getByUuids(List<String> uuids, CancellationToken cancellationToken) {
        return supply(cancellationToken, token -> ops.getByUuids(Objects.requireNonNull(uuids, "uuids")));
    }

    /** Gets every record in these groups, newest id first (upstream {@code get_by_group_ids}). */
    public final CompletableFuture<List<T>> getByGroupIds(List<String> groupIds) {
        return getByGroupIds(groupIds, null, null, null);
    }

    /**
     * Gets records in these groups, newest id first, one page at a time (upstream {@code get_by_group_ids}).
     *
     * @param groupIds the groups
     * @param limit the page size, or {@code null} for every record
     * @param uuidCursor only ids that sort strictly before this one, or {@code null}
     * @param cancellationToken cancels the call; may be {@code null}
     */
    public final CompletableFuture<List<T>> getByGroupIds(List<String> groupIds, Integer limit, String uuidCursor,
            CancellationToken cancellationToken) {
        return supply(cancellationToken,
                token -> ops.getByGroupIds(Objects.requireNonNull(groupIds, "groupIds"), limit, uuidCursor));
    }

    /** Runs before {@link #save}: embeds what the record type needs. Does nothing by default. */
    void prepareSave(T item, CancellationToken cancellationToken) {
    }

    final <R> CompletableFuture<R> supply(CancellationToken cancellationToken, Function<CancellationToken, R> body) {
        return Futures.supply(executor, cancellationToken, body);
    }

    final CompletableFuture<Void> run(CancellationToken cancellationToken, Consumer<CancellationToken> body) {
        return Futures.run(executor, cancellationToken, body);
    }
}
