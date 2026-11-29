// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import java.util.List;

/** None of a list of edges was found. */
public final class EdgesNotFoundException extends GraphitiException {
    private final List<String> uuids;

    public EdgesNotFoundException(List<String> uuids) {
        super("None of the edges for " + PythonFormat.list(uuids) + " were found.");
        this.uuids = List.copyOf(uuids);
    }

    /** The ids that were looked up. */
    public List<String> getUuids() {
        return uuids;
    }
}
