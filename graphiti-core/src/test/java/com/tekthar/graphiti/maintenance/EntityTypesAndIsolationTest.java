// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported in part from tests/test_entity_exclusion_int.py and tests/utils/maintenance/test_dangling_endpoint_merge.py
// (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.TestHarness.entity;
import static com.tekthar.graphiti.maintenance.TestHarness.episodeInGroup;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.EntityTypeValidationException;
import com.tekthar.graphiti.maintenance.DedupHelpers.DedupResolutionState;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.prompts.Nullable;
import com.tekthar.graphiti.prompts.PromptNames;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class EntityTypesAndIsolationTest {
    @JsonClassDescription("A person.")
    static final class Person {
        @Nullable
        String firstName;
    }

    @JsonClassDescription("An organization.")
    static final class Organization {
    }

    static final class BadSummary {
        @Nullable
        String summary;
    }

    static final class BadGroup {
        @JsonProperty("group_id")
        @Nullable
        String tenant;
    }

    private static Map<String, Class<?>> types() {
        Map<String, Class<?>> types = new LinkedHashMap<>();
        types.put("Person", Person.class);
        types.put("Organization", Organization.class);
        return types;
    }

    @Nested
    class EntityTypesUtilsTests {
        @Test
        void validationValidExcludedTypes() {
            assertTrue(EntityTypesUtils.validateExcludedEntityTypes(Collections.singletonList("Entity"), types()));
            assertTrue(EntityTypesUtils.validateExcludedEntityTypes(Collections.singletonList("Person"), types()));
            assertTrue(EntityTypesUtils.validateExcludedEntityTypes(Arrays.asList("Entity", "Person"), types()));
            assertTrue(EntityTypesUtils.validateExcludedEntityTypes(null, types()));
            assertTrue(EntityTypesUtils.validateExcludedEntityTypes(Collections.emptyList(), types()));
        }

        @Test
        void validationInvalidExcludedTypes() {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> EntityTypesUtils.validateExcludedEntityTypes(Collections.singletonList("InvalidType"),
                            types()));
            assertTrue(e.getMessage().startsWith(
                    "Invalid excluded entity types: ['InvalidType']. Available types: ['Entity', 'Organization', "
                            + "'Person']"), e.getMessage());
            assertThrows(IllegalArgumentException.class, () -> EntityTypesUtils.validateExcludedEntityTypes(
                    Arrays.asList("Person", "NonExistentType"), types()));
        }

        @Test
        void validateEntityTypesRejectsProtectedNames() {
            assertTrue(EntityTypesUtils.validateEntityTypes(null));
            assertTrue(EntityTypesUtils.validateEntityTypes(types()));

            EntityTypeValidationException e = assertThrows(EntityTypeValidationException.class,
                    () -> EntityTypesUtils.validateEntityTypes(Collections.singletonMap("Bad", BadSummary.class)));
            assertEquals("summary", e.getEntityTypeAttribute());
            assertEquals("Bad", e.getEntityType());

            assertThrows(EntityTypeValidationException.class,
                    () -> EntityTypesUtils.validateEntityTypes(Collections.singletonMap("Bad", BadGroup.class)));
        }

        @Test
        void descriptionAndFieldsComeFromAnnotations() {
            assertEquals("A person.", EntityTypesUtils.getDescription(Person.class));
            assertNull(EntityTypesUtils.getDescription(BadSummary.class));
            assertEquals(Collections.singletonList("first_name"), EntityTypesUtils.getFields(Person.class).stream()
                    .map(EntityTypesUtils.AttributeField::getName).collect(Collectors.toList()));
            assertTrue(EntityTypesUtils.getFields(Organization.class).isEmpty());
        }
    }

    /** Entities never merge across groups (graphiti-net issue #1). */
    @Nested
    class GroupIsolationTests {
        @Test
        void sameNameInTwoGroupsResolvesToTwoDistinctEntities() {
            TestHarness h = new TestHarness();
            EntityNode inA = entity("Alice Smith").group("group-a").build();
            h.store(inA);

            EntityNode extractedA = entity("Alice Smith").group("group-a").build();
            EntityNode extractedB = entity("Alice Smith").group("group-b").build();
            NodeOperations.ResolvedNodes resolvedA = NodeOperations.resolveExtractedNodes(h.clients,
                    Collections.singletonList(extractedA), episodeInGroup("group-a"), Collections.emptyList());
            NodeOperations.ResolvedNodes resolvedB = NodeOperations.resolveExtractedNodes(h.clients,
                    Collections.singletonList(extractedB), episodeInGroup("group-b"), Collections.emptyList());

            assertEquals(inA.getUuid(), resolvedA.getResolvedNodes().get(0).getUuid());
            assertEquals(extractedB.getUuid(), resolvedB.getResolvedNodes().get(0).getUuid());
            assertEquals("group-b", resolvedB.getResolvedNodes().get(0).getGroupId());
            assertEquals(extractedB.getUuid(), resolvedB.getUuidMap().get(extractedB.getUuid()));
            assertTrue(resolvedB.getDuplicatePairs().isEmpty());
            assertTrue(h.llm.calls.isEmpty());
        }

        @Test
        void candidateCollectionNeverReturnsNodesFromAnotherGroup() {
            TestHarness h = new TestHarness();
            EntityNode a = entity("Alice").group("group-a").build();
            EntityNode b = entity("Alice").group("group-b").build();
            EntityNode bOther = entity("Alicia Keys").group("group-b").build();
            h.store(a, b, bOther);
            EntityNode overrideFromB = entity("Alice").group("group-b").build();

            List<List<EntityNode>> result = NodeOperations.collectCandidateNodes(h.clients,
                    Arrays.asList(entity("Alice").group("group-a").build(),
                            entity("Alicia Keys").group("group-a").build()),
                    Collections.singletonList(overrideFromB), null, CancellationToken.NONE);

            for (List<EntityNode> candidates : result) {
                for (EntityNode n : candidates) {
                    assertEquals("group-a", n.getGroupId());
                }
            }
            assertEquals(Collections.singletonList(a.getUuid()),
                    result.get(0).stream().map(EntityNode::getUuid).collect(Collectors.toList()));
        }

        @Test
        void llmChoiceOfACandidateInAnotherGroupIsIgnored() {
            TestHarness h = new TestHarness();
            h.llm.respond(PromptNames.DEDUPE_NODES_NODES,
                    "{\"entity_resolutions\": [{\"id\": 0, \"name\": \"Dizzy\", \"duplicate_candidate_id\": 0}]}");
            EntityNode extracted = entity("Dizzy").group("group-a").build();
            EntityNode foreign = entity("Dizzy Gillespie").group("group-b").build();
            DedupResolutionState state = new DedupResolutionState(1);
            state.getUnresolvedIndices().add(0);

            NodeOperations.resolveWithLlm(h.clients, Collections.singletonList(extracted),
                    DedupHelpers.buildCandidateIndexes(Collections.singletonList(foreign)), state,
                    TestHarness.episode(), Collections.emptyList(), null, CancellationToken.NONE);

            assertSame(extracted, state.getResolvedNodes().get(0));
            assertTrue(state.getDuplicatePairs().isEmpty());
        }
    }

    /**
     * The node side of upstream's dangling-endpoint tests: a materialised endpoint resolves like any other extracted
     * entity.
     */
    @Nested
    class DanglingEndpointNodeTests {
        @Test
        void materializedEndpointResolvesOntoExistingGraphNode() {
            TestHarness h = new TestHarness();
            EntityNode canonical = entity("version 2.18.1").group("group_1").uuid("canonical-version").build();
            h.store(canonical);
            List<EntityNode> nodes = new ArrayList<>(
                    Collections.singletonList(entity("AMI").group("group_1").uuid("ami-uuid").build()));
            Map<String, EntityNode> nameToNode = nameToNode(nodes);

            EntityNode materialized = DanglingEndpoints.materializeDanglingEndpointNode("version 2.18.1", "group_1",
                    nameToNode, nodes);
            NodeOperations.ResolvedNodes resolved = NodeOperations.resolveExtractedNodes(h.clients,
                    Collections.singletonList(materialized), episodeInGroup("group_1"), Collections.emptyList());

            assertEquals("canonical-version", resolved.getUuidMap().get(materialized.getUuid()));
            assertEquals("canonical-version", resolved.getResolvedNodes().get(0).getUuid());
            assertTrue(h.llm.calls.isEmpty());
        }

        @Test
        void materializedEndpointReusesSameNameNodeFromThisEpisode() {
            EntityNode resolvedVersion = entity("version 2.18.1").group("group_1").uuid("resolved-version").build();
            List<EntityNode> nodes = new ArrayList<>(Arrays.asList(
                    entity("AMI").group("group_1").uuid("ami-uuid").build(), resolvedVersion));
            Map<String, EntityNode> nameToNode = nameToNode(nodes);

            EntityNode node = DanglingEndpoints.materializeDanglingEndpointNode("Version 2.18.1 ", "group_1",
                    nameToNode, nodes);

            assertSame(resolvedVersion, node);
            assertEquals(Arrays.asList("ami-uuid", "resolved-version"),
                    nodes.stream().map(EntityNode::getUuid).collect(Collectors.toList()));
        }

        private Map<String, EntityNode> nameToNode(List<EntityNode> nodes) {
            Map<String, EntityNode> map = new HashMap<>();
            for (EntityNode n : nodes) {
                map.put(DedupHelpers.normalizeStringExact(n.getName()), n);
            }
            return map;
        }
    }
}
