// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import java.util.List;

/** Storage for one record type. */
public interface RecordOperations<T> {
    /** Saves (upserts) one record. */
    void save(T item);

    /** Saves (upserts) several records. */
    void saveBulk(List<T> items);

    /** Deletes one record. */
    void delete(T item);

    /** Deletes records by id. Unknown ids are ignored. */
    void deleteByUuids(List<String> uuids);

    /**
     * The record with this id.
     *
     * @throws com.tekthar.graphiti.NodeNotFoundException for a node type, when there is no such record
     * @throws com.tekthar.graphiti.EdgeNotFoundException for an edge type, when there is no such record
     */
    T getByUuid(String uuid);

    /** The records with these ids; missing ids are skipped. */
    List<T> getByUuids(List<String> uuids);

    /**
     * Records in these groups, in descending {@code uuid} order.
     *
     * @param groupIds the groups; an empty list returns nothing
     * @param limit the page size, or {@code null} for all
     * @param uuidCursor only ids that sort strictly before this one, or {@code null}
     */
    List<T> getByGroupIds(List<String> groupIds, Integer limit, String uuidCursor);

    /** All records in these groups, in descending {@code uuid} order. */
    default List<T> getByGroupIds(List<String> groupIds) {
        return getByGroupIds(groupIds, null, null);
    }
}
