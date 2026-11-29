// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: how InProcessSearchOperations gets the records to search.

package com.tekthar.graphiti.driver.inprocess;

import java.util.List;
import java.util.function.Function;

/**
 * Gives {@link InProcessSearchOperations} a consistent view of the graph for one call. The in-memory driver runs the
 * reader under its lock; a driver over tables that cannot search loads the records (or serves them from a cache) and
 * runs the reader on a {@link GraphRecords}.
 */
@FunctionalInterface
public interface GraphSource {
    /**
     * Runs {@code reader} on a view of the graph that does not change during the call, and returns its result.
     *
     * @param groupIds the groups the call restricts its results to, or {@code null} for every group. A hint only:
     *     full-text statistics cover every record in the view (as upstream's Lucene index covers every group), and
     *     breadth-first search crosses groups, so a source that loads only these groups ranks and traverses on less
     *     than the whole graph. Breadth-first and connected-node lookups always pass {@code null}.
     * @param reader the search to run; it must not keep the view
     */
    <T> T read(List<String> groupIds, Function<InProcessGraph, T> reader);
}
