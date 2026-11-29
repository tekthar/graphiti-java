// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

/** A node was not found. */
public final class NodeNotFoundException extends GraphitiException {
    private final String uuid;

    public NodeNotFoundException(String uuid) {
        super("node " + uuid + " not found");
        this.uuid = uuid;
    }

    /** The id that was looked up. */
    public String getUuid() {
        return uuid;
    }
}
