// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/helpers.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.utils;

import com.tekthar.graphiti.GroupIdValidationException;
import com.tekthar.graphiti.NodeLabelValidationException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Input validation shared by ingestion and search. */
public final class Validation {
    // \z rather than $: $ also matches before a trailing newline; reject it for values that end up in queries.
    private static final Pattern GROUP_ID = Pattern.compile("^[a-zA-Z0-9_-]+\\z");
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*\\z");

    private Validation() {
    }

    /**
     * Checks that a group id contains only ASCII letters, digits, dashes and underscores. An empty or {@code null}
     * group id is allowed.
     *
     * @throws GroupIdValidationException the group id contains other characters
     */
    public static void validateGroupId(String groupId) {
        if (groupId == null || groupId.isEmpty()) {
            return;
        }
        if (!GROUP_ID.matcher(groupId).matches()) {
            throw new GroupIdValidationException(groupId);
        }
    }

    /** Checks each group id with {@link #validateGroupId}. A {@code null} list is allowed. */
    public static void validateGroupIds(Iterable<String> groupIds) {
        if (groupIds == null) {
            return;
        }
        for (String groupId : groupIds) {
            validateGroupId(groupId);
        }
    }

    /**
     * Checks that each node label starts with a letter or underscore and contains only ASCII letters, digits and
     * underscores. A {@code null} or empty list is allowed.
     *
     * @throws NodeLabelValidationException one or more labels are invalid; all of them are reported
     */
    public static void validateNodeLabels(Iterable<String> nodeLabels) {
        if (nodeLabels == null) {
            return;
        }
        List<String> invalid = new ArrayList<>();
        for (String label : nodeLabels) {
            if (label == null || !SAFE_IDENTIFIER.matcher(label).matches()) {
                invalid.add(String.valueOf(label));
            }
        }
        if (!invalid.isEmpty()) {
            throw new NodeLabelValidationException(invalid);
        }
    }
}
