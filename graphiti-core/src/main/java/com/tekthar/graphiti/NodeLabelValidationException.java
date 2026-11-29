// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import java.util.List;
import java.util.stream.Collectors;

/**
 * One or more node labels are not safe identifiers: they must start with a letter or underscore and contain only
 * letters, digits and underscores.
 */
public final class NodeLabelValidationException extends GraphitiException {
    private final List<String> nodeLabels;

    public NodeLabelValidationException(List<String> nodeLabels) {
        super("node_labels must start with a letter or underscore and contain only alphanumeric characters or "
                + "underscores: " + nodeLabels.stream().map(l -> "\"" + l + "\"").collect(Collectors.joining(", ")));
        this.nodeLabels = List.copyOf(nodeLabels);
    }

    /** The rejected labels. */
    public List<String> getNodeLabels() {
        return nodeLabels;
    }
}
