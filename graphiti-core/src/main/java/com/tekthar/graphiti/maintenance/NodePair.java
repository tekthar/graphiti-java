// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: graphiti-net uses the tuple (EntityNode Extracted, EntityNode Resolved).

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.models.EntityNode;
import java.util.Objects;

/**
 * Two entities, one a duplicate of the other: the extracted (or duplicate) entity and the canonical entity it resolved
 * to. Equal when both sides are the same instances.
 */
public final class NodePair {
    private final EntityNode extracted;
    private final EntityNode resolved;

    public NodePair(EntityNode extracted, EntityNode resolved) {
        this.extracted = Objects.requireNonNull(extracted, "extracted");
        this.resolved = Objects.requireNonNull(resolved, "resolved");
    }

    /** The extracted (duplicate) entity. */
    public EntityNode getExtracted() {
        return extracted;
    }

    /** The canonical entity. */
    public EntityNode getResolved() {
        return resolved;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof NodePair)) {
            return false;
        }
        NodePair other = (NodePair) o;
        return extracted == other.extracted && resolved == other.resolved;
    }

    @Override
    public int hashCode() {
        return 31 * System.identityHashCode(extracted) + System.identityHashCode(resolved);
    }

    @Override
    public String toString() {
        return "(" + extracted.getUuid() + " -> " + resolved.getUuid() + ")";
    }
}
