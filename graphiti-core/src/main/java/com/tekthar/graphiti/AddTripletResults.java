// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (AddTripletResults) (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import java.util.List;

/** What {@link Graphiti#addTriplet} saved (upstream {@code AddTripletResults}). */
public final class AddTripletResults {
    private final List<EntityNode> nodes;
    private final List<EntityEdge> edges;

    public AddTripletResults(List<EntityNode> nodes, List<EntityEdge> edges) {
        this.nodes = Results.list(nodes);
        this.edges = Results.list(edges);
    }

    /** The source and target entities, as saved. */
    public List<EntityNode> getNodes() {
        return nodes;
    }

    /** The fact, as resolved, followed by the facts it invalidated. */
    public List<EntityEdge> getEdges() {
        return edges;
    }
}
