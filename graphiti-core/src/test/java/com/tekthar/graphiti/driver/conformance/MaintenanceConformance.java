// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/Conformance/GraphDriverConformanceTests.Maintenance.cs
// (no upstream counterpart).

package com.tekthar.graphiti.driver.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.Neighbor;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.SagaNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Clean-up, schema and community helpers. Part of {@link DriverConformanceSuite}. */
public abstract class MaintenanceConformance extends FilterConformance {
    private GraphMaintenanceOperations graphOps() {
        return driver().graphOps();
    }

    private String saveOneOfEverything(String group) {
        EpisodicNode episode = episode(group, "episode");
        EntityNode entity = entity(group, "entity");
        EntityNode other = entity(group, "other");
        CommunityNode community = community(group, "community");
        SagaNode saga = saga(group, "saga");
        save(episode);
        save(entity, other);
        save(community);
        save(saga);
        save(mention(group, episode, entity));
        save(fact(group, entity, other));
        save(member(group, community, entity));
        save(hasEpisode(group, saga, episode));
        EpisodicNode next = episode(group, "next");
        save(next);
        save(nextEpisode(group, episode, next));
        return group;
    }

    private int countRecords(String group) {
        List<String> g = List.of(group);
        return driver().episodeNodeOps().getByGroupIds(g).size()
                + driver().entityNodeOps().getByGroupIds(g).size()
                + driver().communityNodeOps().getByGroupIds(g).size()
                + driver().sagaNodeOps().getByGroupIds(g).size()
                + driver().episodicEdgeOps().getByGroupIds(g).size()
                + driver().entityEdgeOps().getByGroupIds(g).size()
                + driver().communityEdgeOps().getByGroupIds(g).size()
                + driver().hasEpisodeEdgeOps().getByGroupIds(g).size()
                + driver().nextEpisodeEdgeOps().getByGroupIds(g).size();
    }

    @Test
    public void clearDataRemovesEveryRecordInTheGivenGroups() {
        String group = saveOneOfEverything(newGroup());
        String second = saveOneOfEverything(newGroup());
        String kept = saveOneOfEverything(newGroup());
        assertEquals(11, countRecords(group));

        graphOps().clearData(List.of(group, second));

        assertEquals(0, countRecords(group));
        assertEquals(0, countRecords(second));
        assertEquals(11, countRecords(kept));
        graphOps().clearData(List.of());
        assertEquals(11, countRecords(kept));
    }

    @Test
    public void clearDataWithNoGroupsRemovesEverything() {
        if (!isIsolated()) {
            return;
        }

        String group = saveOneOfEverything(newGroup());
        String other = saveOneOfEverything(newGroup());

        graphOps().clearData(null);

        assertEquals(0, countRecords(group));
        assertEquals(0, countRecords(other));
        assertTrue(graphOps().getEntityGroupIds().isEmpty());
    }

    @Test
    public void buildIndicesAndConstraintsIsRepeatableAndKeepsData() {
        String group = saveOneOfEverything(newGroup());
        graphOps().buildIndicesAndConstraints(false);
        graphOps().buildIndicesAndConstraints(false);
        assertEquals(11, countRecords(group));
    }

    @Test
    public void entityProjectionCountsFactsBetweenNeighboursInTheGroup() {
        String group = newGroup();
        EntityNode a = entity(group, "A");
        EntityNode b = entity(group, "B");
        EntityNode c = entity(group, "C");
        EntityNode lonely = entity(group, "lonely");
        EntityNode stranger = entity(newGroup(), "stranger");
        save(a, b, c, lonely, stranger);
        save(fact(group, a, b), fact(group, b, a), fact(group, a, c), fact(group, a, stranger));
        EpisodicNode episode = episode(group, "episode");
        save(episode);
        save(mention(group, episode, lonely));

        Map<String, List<Neighbor>> projection = graphOps().getEntityProjection(group);

        assertSameSet(List.of(a.getUuid(), b.getUuid(), c.getUuid(), lonely.getUuid()), projection.keySet());
        assertNeighbours(List.of(new Neighbor(b.getUuid(), 2), new Neighbor(c.getUuid(), 1)),
                projection.get(a.getUuid()));
        assertNeighbours(List.of(new Neighbor(a.getUuid(), 2)), projection.get(b.getUuid()));
        assertNeighbours(List.of(new Neighbor(a.getUuid(), 1)), projection.get(c.getUuid()));
        assertTrue(projection.get(lonely.getUuid()).isEmpty());
        assertTrue(graphOps().getEntityProjection(newGroup()).isEmpty());
    }

    private static void assertNeighbours(List<Neighbor> expected, List<Neighbor> actual) {
        Comparator<Neighbor> byNode = Comparator.comparing(Neighbor::getNodeUuid);
        assertEquals(expected.stream().sorted(byNode).collect(Collectors.toList()),
                actual.stream().sorted(byNode).collect(Collectors.toList()));
    }

    @Test
    public void entityGroupIdsAreTheDistinctGroupsWithEntities() {
        String group = newGroup();
        String other = newGroup();
        String episodesOnly = newGroup();
        save(entity(group, "a"), entity(group, "b"), entity(other, "c"));
        save(episode(episodesOnly, "episode"));
        save(community(episodesOnly, "community"));

        List<String> groupIds = graphOps().getEntityGroupIds();

        assertEquals(1, groupIds.stream().filter(id -> id.equals(group)).count());
        assertEquals(1, groupIds.stream().filter(id -> id.equals(other)).count());
        assertFalse(groupIds.contains(episodesOnly));
        if (isIsolated()) {
            assertSameSet(List.of(group, other), groupIds);
        }
    }

    @Test
    public void removeCommunitiesRemovesCommunitiesAndMembershipsInTheGivenGroups() {
        String group = newGroup();
        String other = newGroup();
        EntityNode alice = entity(group, "Alice");
        EntityNode bob = entity(other, "Bob");
        save(alice, bob);
        CommunityNode community = community(group, "c1");
        CommunityNode otherCommunity = community(other, "c2");
        save(community, otherCommunity);
        save(member(group, community, alice), member(other, otherCommunity, bob));

        graphOps().removeCommunities(List.of(group));

        assertTrue(driver().communityNodeOps().getByGroupIds(List.of(group)).isEmpty());
        assertTrue(driver().communityEdgeOps().getByGroupIds(List.of(group)).isEmpty());
        assertEquals(1, driver().communityNodeOps().getByGroupIds(List.of(other)).size());
        assertEquals(1, driver().communityEdgeOps().getByGroupIds(List.of(other)).size());
        driver().entityNodeOps().getByUuid(alice.getUuid());
    }

    @Test
    public void removeCommunitiesWithNoOrEmptyGroupsRemovesEveryCommunity() {
        if (!isIsolated()) {
            return;
        }

        String group = newGroup();
        String other = newGroup();
        EntityNode alice = entity(group, "Alice");
        save(alice);
        CommunityNode community = community(group, "c1");
        save(community, community(other, "c2"));
        save(member(group, community, alice));

        graphOps().removeCommunities(null);
        assertTrue(driver().communityNodeOps().getByGroupIds(List.of(group, other)).isEmpty());
        assertTrue(driver().communityEdgeOps().getByGroupIds(List.of(group)).isEmpty());

        save(community(group, "c3"));
        graphOps().removeCommunities(List.of());
        assertTrue(driver().communityNodeOps().getByGroupIds(List.of(group)).isEmpty());
        driver().entityNodeOps().getByUuid(alice.getUuid());
    }

    @Test
    public void mentionedNodesAreTheDistinctEntitiesTheEpisodesMention() {
        String group = newGroup();
        EpisodicNode e1 = episode(group, "one");
        EpisodicNode e2 = episode(group, "two");
        EpisodicNode e3 = episode(group, "three");
        save(e1, e2, e3);
        EntityNode a = entity(group, "A", n -> n.setNameEmbedding(vec(1, 0, 0)));
        EntityNode b = entity(group, "B");
        EntityNode c = entity(group, "C");
        EntityNode d = entity(group, "D");
        save(a, b, c, d);
        save(mention(group, e1, a), mention(group, e1, b), mention(group, e2, b), mention(group, e2, c),
                mention(group, e3, d));

        List<EntityNode> mentioned = graphOps().getMentionedNodes(List.of(e1, e2));

        assertSameNodes(List.of(a, b, c), mentioned);
        assertEntity(a, mentioned.stream().filter(n -> n.getUuid().equals(a.getUuid())).findFirst().get());
        assertTrue(graphOps().getMentionedNodes(List.of()).isEmpty());
    }

    @Test
    public void communitiesByNodesAreTheDistinctCommunitiesOfThoseMembers() {
        String group = newGroup();
        EntityNode a = entity(group, "A");
        EntityNode b = entity(group, "B");
        EntityNode c = entity(group, "C");
        EntityNode d = entity(group, "D");
        save(a, b, c, d);
        CommunityNode c1 = community(group, "c1", vec(1, 0, 0));
        CommunityNode c2 = community(group, "c2");
        CommunityNode c3 = community(group, "c3");
        save(c1, c2, c3);
        save(member(group, c1, a), member(group, c1, b), member(group, c2, c), member(group, c3, d));

        List<CommunityNode> communities = graphOps().getCommunitiesByNodes(List.of(a, b));
        assertSameNodes(List.of(c1), communities);
        assertCommunity(c1, communities.get(0));
        assertSameNodes(List.of(c1, c2), graphOps().getCommunitiesByNodes(List.of(a, c)));
        assertTrue(graphOps().getCommunitiesByNodes(List.of()).isEmpty());
    }

    @Test
    public void neighborCommunitiesAppearOncePerFactAndMembership() {
        String group = newGroup();
        EntityNode x = entity(group, "X");
        EntityNode a = entity(group, "A");
        EntityNode b = entity(group, "B");
        EntityNode c = entity(group, "C");
        EntityNode far = entity(group, "far");
        save(x, a, b, c, far);

        // A is joined to X by two facts, so its community counts twice, as upstream's
        // MATCH (c:Community)-[:HAS_MEMBER]->(m:Entity)-[:RELATES_TO]-(n:Entity {uuid: $entity_uuid}).
        save(fact(group, x, a), fact(group, a, x), fact(group, b, x), fact(group, x, c), fact(group, c, far));
        CommunityNode c1 = community(group, "c1");
        CommunityNode c2 = community(group, "c2");
        CommunityNode c3 = community(group, "c3");
        save(c1, c2, c3);
        save(member(group, c1, a), member(group, c1, b), member(group, c2, c), member(group, c3, far));

        List<CommunityNode> communities = graphOps().getNeighborCommunities(x.getUuid());

        List<String> expected = new ArrayList<>(List.of(c1.getUuid(), c1.getUuid(), c1.getUuid(), c2.getUuid()));
        assertEquals(sorted(expected), sorted(nodeIds(communities)));
        assertCommunity(c2, communities.stream().filter(n -> n.getUuid().equals(c2.getUuid())).findFirst().get());
        assertTrue(graphOps().getNeighborCommunities(newUuid()).isEmpty());
    }

    @Test
    public void episodeMentionsAreCountedPerEntity() {
        String group = newGroup();
        EpisodicNode e1 = episode(group, "one");
        EpisodicNode e2 = episode(group, "two");
        save(e1, e2);
        EntityNode a = entity(group, "A");
        EntityNode b = entity(group, "B");
        EntityNode c = entity(group, "C");
        save(a, b, c);
        // Every mention edge counts, as upstream's count(*), even two from the same episode.
        save(mention(group, e1, a), mention(group, e2, a), mention(group, e1, b), mention(group, e1, a));

        String unknown = newUuid();
        Map<String, Integer> counts = graphOps().countEpisodeMentions(
                List.of(a.getUuid(), b.getUuid(), c.getUuid(), unknown));

        assertEquals(3, counts.get(a.getUuid()));
        assertEquals(1, counts.get(b.getUuid()));
        assertEquals(0, counts.get(c.getUuid()));
        assertEquals(0, counts.get(unknown));
        assertEquals(4, counts.size());
        assertTrue(graphOps().countEpisodeMentions(List.of()).isEmpty());
    }
}
