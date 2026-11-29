// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import java.util.List;

/** No nodes were found for a list of group ids. */
public final class GroupsNodesNotFoundException extends GraphitiException {
    private final List<String> groupIds;

    public GroupsNodesNotFoundException(List<String> groupIds) {
        super("no nodes found for group ids " + PythonFormat.list(groupIds));
        this.groupIds = List.copyOf(groupIds);
    }

    /** The group ids that were searched. */
    public List<String> getGroupIds() {
        return groupIds;
    }
}
