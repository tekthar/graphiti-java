// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the saga: str | SagaNode | None parameter) (Graphiti v0.31.2), by way of
// graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.models.SagaNode;
import java.util.Objects;

/**
 * The saga an episode joins: either a saga name, looked up in the episode's group and created if missing, or a saga
 * node. Upstream's {@code saga: str | SagaNode | None}.
 */
public final class SagaReference {
    private final String name;
    private final SagaNode node;

    private SagaReference(String name, SagaNode node) {
        this.name = name;
        this.node = node;
    }

    /** A saga given by name. */
    public static SagaReference of(String name) {
        return new SagaReference(Objects.requireNonNull(name, "name"), null);
    }

    /** A saga given as a node. */
    public static SagaReference of(SagaNode node) {
        return new SagaReference(null, Objects.requireNonNull(node, "node"));
    }

    /** The saga's name, when given by name; otherwise {@code null}. */
    public String getName() {
        return name;
    }

    /** The saga node, when given as a node; otherwise {@code null}. */
    public SagaNode getNode() {
        return node;
    }
}
