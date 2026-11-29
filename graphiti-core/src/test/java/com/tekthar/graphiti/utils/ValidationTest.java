// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Utils/ValidationTests.cs.

package com.tekthar.graphiti.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.EdgeNotFoundException;
import com.tekthar.graphiti.EdgesNotFoundException;
import com.tekthar.graphiti.GroupIdValidationException;
import com.tekthar.graphiti.GroupsNodesNotFoundException;
import com.tekthar.graphiti.NodeLabelValidationException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class ValidationTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"tenant_42", "user-abc-123", "ABC"})
    void validGroupIdsPass(String groupId) {
        Validation.validateGroupId(groupId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"group id", "a'b", "a/b", "café", "abc\n", "g\" OR 1=1 --"})
    void invalidGroupIdsThrow(String groupId) {
        GroupIdValidationException ex = assertThrows(GroupIdValidationException.class,
                () -> Validation.validateGroupId(groupId));
        assertTrue(ex.getMessage().contains("must contain only alphanumeric"));
        assertEquals(groupId, ex.getGroupId());
    }

    @Test
    void groupIdListsAreCheckedItemByItem() {
        Validation.validateGroupIds(null);
        Validation.validateGroupIds(List.of("a", "b-c"));
        assertThrows(GroupIdValidationException.class, () -> Validation.validateGroupIds(List.of("a", "b c")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Person", "_private", "Entity2"})
    void validLabelsPass(String label) {
        Validation.validateNodeLabels(List.of(label));
    }

    @Test
    void allInvalidLabelsAreReported() {
        NodeLabelValidationException ex = assertThrows(NodeLabelValidationException.class,
                () -> Validation.validateNodeLabels(List.of("Person", "2fast", "has space", "Ok_1")));

        assertEquals(List.of("2fast", "has space"), ex.getNodeLabels());
        assertEquals("node_labels must start with a letter or underscore and contain only alphanumeric characters or "
                + "underscores: \"2fast\", \"has space\"", ex.getMessage());
    }

    @Test
    void errorMessagesMatchUpstream() {
        assertEquals("edge abc not found", new EdgeNotFoundException("abc").getMessage());
        assertEquals("None of the edges for ['a', 'b'] were found.",
                new EdgesNotFoundException(List.of("a", "b")).getMessage());
        assertEquals("no nodes found for group ids ['g']", new GroupsNodesNotFoundException(List.of("g")).getMessage());
    }
}
