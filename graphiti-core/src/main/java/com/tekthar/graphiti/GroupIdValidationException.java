// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

/** A group id contains characters other than ASCII letters, digits, dashes and underscores. */
public final class GroupIdValidationException extends GraphitiException {
    private final String groupId;

    public GroupIdValidationException(String groupId) {
        super("group_id \"" + groupId + "\" must contain only alphanumeric characters, dashes, or underscores");
        this.groupId = groupId;
    }

    /** The rejected group id. */
    public String getGroupId() {
        return groupId;
    }
}
