// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_remove_communities.py and the community tests of tests/test_graphiti_mock.py
// (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.driver.Neighbor;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.prompts.PromptNames;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class CommunityOperationsTest {
    private static final OffsetDateTime NOW = OffsetDateTime.now(ZoneOffset.UTC);

    /** Builds a projection: node, then (neighbour, count) pairs, then the next node after a {@code null}. */
    private static Map<String, List<Neighbor>> projection(Object... entries) {
        Map<String, List<Neighbor>> map = new LinkedHashMap<>();
        String current = null;
        for (int i = 0; i < entries.length; i++) {
            Object e = entries[i];
            if (e == null) {
                current = null;
            } else if (current == null) {
                current = (String) e;
                map.put(current, new ArrayList<>());
            } else {
                map.get(current).add(new Neighbor((String) e, (Integer) entries[++i]));
            }
        }
        return map;
    }

    private static List<Set<String>> asSets(List<List<String>> clusters) {
        return clusters.stream().map(HashSet::new).collect(Collectors.toList());
    }

    private static Set<String> set(String... values) {
        return new HashSet<>(Arrays.asList(values));
    }

    @Test
    void labelPropagationKeepsIsolatedNodesApart() {
        List<List<String>> clusters = CommunityOperations.labelPropagation(projection("a", null, "b", null, "c"));
        assertEquals(3, clusters.size());
    }

    @Test
    void labelPropagationJoinsAConnectedPairIntoOneCluster() {
        List<List<String>> clusters = CommunityOperations.labelPropagation(
                projection("a", "b", 1, null, "b", "a", 1));
        assertEquals(Collections.singletonList(set("a", "b")), asSets(clusters));
    }

    @Test
    void labelPropagationSeparatesTwoComponents() {
        List<List<String>> clusters = CommunityOperations.labelPropagation(projection(
                "a", "b", 1, null, "b", "a", 1, null, "c", "d", 1, null, "d", "c", 1));
        List<Set<String>> sets = asSets(clusters);
        assertEquals(2, sets.size());
        assertTrue(sets.contains(set("a", "b")));
        assertTrue(sets.contains(set("c", "d")));
    }

    @Test
    void labelPropagationTriangleConvergesOnTheHighestId() {
        List<List<String>> clusters = CommunityOperations.labelPropagation(projection(
                "a", "b", 1, "c", 1, null, "b", "a", 1, "c", 1, null, "c", "a", 1, "b", 1));
        assertEquals(Collections.singletonList(set("a", "b", "c")), asSets(clusters));
    }

    @Test
    void labelPropagationStopsOnAnOscillatingPair() {
        // Two facts between a and b make them swap communities every round; upstream never returns here.
        List<List<String>> clusters = CommunityOperations.labelPropagation(
                projection("a", "b", 2, null, "b", "a", 2));
        assertEquals(2, clusters.stream().mapToInt(List::size).sum());
    }

    @Test
    void labelPropagationStarJoinsTheHub() {
        // Every leaf has one edge to the hub; the leaves take the higher community id and converge.
        List<List<String>> clusters = CommunityOperations.labelPropagation(projection(
                "hub", "x", 1, "y", 1, "z", 1, null, "x", "hub", 1, null, "y", "hub", 1, null, "z", "hub", 1));
        assertEquals(Collections.singletonList(set("hub", "x", "y", "z")), asSets(clusters));
    }

    private static CommunityNode community(String name, String groupId) {
        CommunityNode node = new CommunityNode(name, groupId);
        node.setCreatedAt(NOW);
        return node;
    }

    private static List<String> uuids(List<CommunityNode> nodes) {
        return nodes.stream().map(CommunityNode::getUuid).collect(Collectors.toList());
    }

    private static String newGroup() {
        return "group_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static EntityNode entity(String group, String name) {
        return entity(group, name, "");
    }

    private static EntityNode entity(String group, String name, String summary) {
        EntityNode node = new EntityNode(name, group);
        node.setLabels(Collections.singletonList("Entity"));
        node.setSummary(summary);
        node.setNameEmbedding(FakeEmbedder.textVector(name));
        return node;
    }

    private static EntityEdge fact(String group, EntityNode source, EntityNode target, String fact) {
        EntityEdge edge = new EntityEdge(group, source.getUuid(), target.getUuid(), NOW, "RELATES_TO", fact);
        edge.setFactEmbedding(FakeEmbedder.textVector(fact));
        return edge;
    }

    private static void save(InMemoryGraphDriver driver, List<EntityNode> nodes, List<EntityEdge> edges) {
        driver.addNodesAndEdgesBulk(Collections.emptyList(), Collections.emptyList(), nodes, edges);
    }

    @Test
    void removeCommunitiesScopedAndUnscoped() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        CommunityNode a = community("a", "group_a");
        CommunityNode b = community("b", "group_b");
        CommunityNode c = community("c", "group_c");
        driver.communityNodeOps().saveBulk(Arrays.asList(a, b, c));

        CommunityOperations.removeCommunities(driver, Arrays.asList("group_a", "group_b"));
        assertEquals(Collections.singletonList(c.getUuid()),
                uuids(driver.communityNodeOps().getByGroupIds(Arrays.asList("group_a", "group_b", "group_c"))));

        // An empty list means no scoping, as upstream: every community goes.
        CommunityOperations.removeCommunities(driver, Collections.emptyList());
        assertTrue(driver.communityNodeOps().getByGroupIds(Collections.singletonList("group_c")).isEmpty());

        driver.communityNodeOps().save(a);
        CommunityOperations.removeCommunities(driver, null);
        assertTrue(driver.communityNodeOps().getByGroupIds(Collections.singletonList("group_a")).isEmpty());
    }

    private static CommunityEdge member(String group, CommunityNode community, EntityNode entity) {
        return new CommunityEdge(group, community.getUuid(), entity.getUuid(), NOW);
    }

    @Test
    void determineEntityCommunity() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        String group = newGroup();
        EntityNode e1 = entity(group, "test_entity_1");
        EntityNode e2 = entity(group, "test_entity_2");
        EntityNode e3 = entity(group, "test_entity_3");
        EntityNode e4 = entity(group, "test_entity_4");
        save(driver, Arrays.asList(e1, e2, e3, e4), Arrays.asList(
                fact(group, e1, e4, "test_entity_1 relates to test_entity_4"),
                fact(group, e2, e4, "test_entity_2 relates to test_entity_4"),
                fact(group, e3, e4, "test_entity_3 relates to test_entity_4")));
        CommunityNode c1 = community("test_community_1", group);
        CommunityNode c2 = community("test_community_2", group);
        driver.communityNodeOps().saveBulk(Arrays.asList(c1, c2));
        driver.communityEdgeOps().saveBulk(Arrays.asList(member(group, c1, e1), member(group, c1, e2),
                member(group, c2, e3)));

        CommunityOperations.EntityCommunity result = CommunityOperations.determineEntityCommunity(driver, e4);
        assertEquals("test_community_1", result.getCommunity().getName());
        assertTrue(result.isNew());

        driver.communityEdgeOps().save(member(group, c1, e4));
        result = CommunityOperations.determineEntityCommunity(driver, e4);
        assertEquals("test_community_1", result.getCommunity().getName());
        assertFalse(result.isNew());

        EntityNode loner = entity(group, "loner");
        save(driver, Collections.singletonList(loner), Collections.emptyList());
        result = CommunityOperations.determineEntityCommunity(driver, loner);
        assertNull(result.getCommunity());
        assertFalse(result.isNew());

        CommunityOperations.removeCommunities(driver, null);
        assertTrue(driver.communityNodeOps().getByUuids(Arrays.asList(c1.getUuid(), c2.getUuid())).isEmpty());
    }

    @Test
    void communityClustersStayWithinGroups() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        String group1 = newGroup();
        String group2 = newGroup();
        EntityNode e1 = entity(group1, "test_entity_1");
        EntityNode e2 = entity(group1, "test_entity_2");
        EntityNode e3 = entity(group2, "test_entity_3");
        EntityNode e4 = entity(group2, "test_entity_4");
        save(driver, Arrays.asList(e1, e2, e3, e4), Arrays.asList(
                fact(group1, e1, e2, "test_entity_1 relates to test_entity_2"),
                fact(group2, e3, e4, "test_entity_3 relates to test_entity_4")));

        List<List<EntityNode>> clusters = CommunityOperations.getCommunityClusters(driver, null, null,
                CancellationToken.NONE);

        List<Set<String>> names = clusters.stream()
                .map(c -> c.stream().map(EntityNode::getName).collect(Collectors.toSet()))
                .collect(Collectors.toList());
        assertEquals(2, names.size());
        assertTrue(names.contains(set("test_entity_1", "test_entity_2")));
        assertTrue(names.contains(set("test_entity_3", "test_entity_4")));

        assertEquals(1, CommunityOperations.getCommunityClusters(driver, Collections.singletonList(group1), null,
                CancellationToken.NONE).size());
    }

    private static FakeLlmClient scripted(String description, String summary) {
        FakeLlmClient llm = new FakeLlmClient();
        llm.respond(PromptNames.SUMMARIZE_NODES_SUMMARY_DESCRIPTION, "{\"description\": \"" + description + "\"}");
        llm.respond(PromptNames.SUMMARIZE_NODES_SUMMARIZE_PAIR, "{\"summary\": \"" + summary + "\"}");
        return llm;
    }

    @Test
    void buildCommunityMergesSummariesPairwiseAndNamesIt() {
        FakeLlmClient llm = scripted("Community name", "Merged.");
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        GraphitiClients clients = GraphitiClients.builder().driver(driver).llmClient(llm)
                .embedder(new FakeEmbedder()).build();
        String group = newGroup();
        List<EntityNode> members = IntStream.range(0, 5).mapToObj(i -> entity(group, "e" + i, "Summary " + i + "."))
                .collect(Collectors.toList());

        CommunityOperations.BuiltCommunity built = CommunityOperations.buildCommunity(clients, members, null,
                CancellationToken.NONE);

        // 5 summaries: 2 pairs (+1 odd), then 1 pair (+1 odd), then 1 pair = 4 merges, then 1 description.
        assertEquals(5, llm.calls.size());
        CommunityNode community = built.getCommunity();
        assertEquals("Community name", community.getName());
        assertEquals("Merged.", community.getSummary());
        assertEquals(Collections.singletonList("Community"), community.getLabels());
        assertEquals(group, community.getGroupId());
        assertEquals(members.stream().map(EntityNode::getUuid).collect(Collectors.toList()),
                built.getEdges().stream().map(CommunityEdge::getTargetNodeUuid).collect(Collectors.toList()));
        for (CommunityEdge e : built.getEdges()) {
            assertEquals(community.getUuid(), e.getSourceNodeUuid());
        }
    }

    @Test
    void updateCommunityFoldsANewMemberIn() {
        FakeLlmClient llm = scripted("Renamed", "Merged summary.");
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        GraphitiClients clients = GraphitiClients.builder().driver(driver).llmClient(llm)
                .embedder(new FakeEmbedder()).build();
        String group = newGroup();
        EntityNode memberNode = entity(group, "member");
        EntityNode newcomer = entity(group, "newcomer", "New summary.");
        save(driver, Arrays.asList(memberNode, newcomer),
                Collections.singletonList(fact(group, newcomer, memberNode, "newcomer knows member")));
        CommunityNode community = community("old", group);
        community.setSummary("Old.");
        driver.communityNodeOps().save(community);
        driver.communityEdgeOps().save(member(group, community, memberNode));

        CommunityOperations.Communities result = CommunityOperations.updateCommunity(clients, newcomer,
                CancellationToken.NONE);

        assertEquals(1, result.getCommunities().size());
        CommunityNode updated = result.getCommunities().get(0);
        assertEquals("Renamed", updated.getName());
        assertEquals("Merged summary.", updated.getSummary());
        assertEquals(1, result.getEdges().size());
        assertEquals(newcomer.getUuid(), result.getEdges().get(0).getTargetNodeUuid());
        CommunityNode stored = driver.communityNodeOps().getByUuid(community.getUuid());
        assertEquals("Renamed", stored.getName());
        driver.communityNodeOps().loadNameEmbedding(stored);
        assertNotNull(stored.getNameEmbedding());

        EntityNode loner = entity(group, "loner");
        save(driver, Collections.singletonList(loner), Collections.emptyList());
        CommunityOperations.Communities none = CommunityOperations.updateCommunity(clients, loner,
                CancellationToken.NONE);
        assertTrue(none.getCommunities().isEmpty());
        assertTrue(none.getEdges().isEmpty());
    }
}
