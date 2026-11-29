// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemoryGraphMaintenanceOperations.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.inmemory;

import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.Neighbor;
import com.tekthar.graphiti.driver.inprocess.RecordCopies;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Clean-up and community helpers over the in-memory graph. */
final class InMemoryGraphMaintenanceOperations implements GraphMaintenanceOperations {
    private final InMemoryStore store;

    InMemoryGraphMaintenanceOperations(InMemoryStore store) {
        this.store = store;
    }

    @Override
    public void clearData(List<String> groupIds) {
        synchronized (store.gate) {
            store.clear(groupIds);
        }
    }

    /** Nothing to build: the in-memory graph has no schema. */
    @Override
    public void buildIndicesAndConstraints(boolean deleteExisting) {
    }

    @Override
    public Map<String, List<Neighbor>> getEntityProjection(String groupId) {
        synchronized (store.gate) {
            Map<String, Map<String, Integer>> counts = new LinkedHashMap<>();
            for (EntityNode n : store.entities.values()) {
                if (n.getGroupId().equals(groupId)) {
                    counts.put(n.getUuid(), new TreeMap<>());
                }
            }
            for (EntityEdge edge : store.entityEdges.values()) {
                Map<String, Integer> fromSource = counts.get(edge.getSourceNodeUuid());
                Map<String, Integer> fromTarget = counts.get(edge.getTargetNodeUuid());
                if (fromSource == null || fromTarget == null) {
                    continue;
                }
                fromSource.merge(edge.getTargetNodeUuid(), 1, Integer::sum);
                if (!edge.getSourceNodeUuid().equals(edge.getTargetNodeUuid())) {
                    fromTarget.merge(edge.getSourceNodeUuid(), 1, Integer::sum);
                }
            }

            Map<String, List<Neighbor>> result = new LinkedHashMap<>();
            for (Map.Entry<String, Map<String, Integer>> entry : counts.entrySet()) {
                List<Neighbor> neighbors = new ArrayList<>();
                for (Map.Entry<String, Integer> n : entry.getValue().entrySet()) {
                    neighbors.add(new Neighbor(n.getKey(), n.getValue()));
                }
                result.put(entry.getKey(), neighbors);
            }
            return result;
        }
    }

    @Override
    public List<String> getEntityGroupIds() {
        synchronized (store.gate) {
            Set<String> groups = new TreeSet<>();
            for (EntityNode n : store.entities.values()) {
                groups.add(n.getGroupId());
            }
            return new ArrayList<>(groups);
        }
    }

    @Override
    public void removeCommunities(List<String> groupIds) {
        synchronized (store.gate) {
            List<String> uuids = new ArrayList<>();
            for (CommunityNode c : store.communities.values()) {
                if (groupIds == null || groupIds.isEmpty() || groupIds.contains(c.getGroupId())) {
                    uuids.add(c.getUuid());
                }
            }
            for (String uuid : uuids) {
                store.removeNode(store.communities, uuid);
            }
        }
    }

    @Override
    public List<EntityNode> getMentionedNodes(List<EpisodicNode> episodes) {
        Objects.requireNonNull(episodes, "episodes");
        Set<String> episodeUuids = new HashSet<>();
        for (EpisodicNode e : episodes) {
            episodeUuids.add(e.getUuid());
        }
        synchronized (store.gate) {
            Set<String> targets = new LinkedHashSet<>();
            for (EpisodicEdge e : store.episodicEdges.values()) {
                if (episodeUuids.contains(e.getSourceNodeUuid()) && store.episodes.containsKey(e.getSourceNodeUuid())) {
                    targets.add(e.getTargetNodeUuid());
                }
            }
            List<EntityNode> found = new ArrayList<>();
            for (String uuid : targets) {
                EntityNode node = store.entities.get(uuid);
                if (node != null) {
                    found.add(node);
                }
            }
            found.sort(Comparator.comparing(EntityNode::getUuid));
            List<EntityNode> result = new ArrayList<>(found.size());
            for (EntityNode n : found) {
                result.add(RecordCopies.copy(n, false));
            }
            return result;
        }
    }

    @Override
    public List<CommunityNode> getCommunitiesByNodes(List<EntityNode> nodes) {
        Objects.requireNonNull(nodes, "nodes");
        Set<String> nodeUuids = new HashSet<>();
        for (EntityNode n : nodes) {
            nodeUuids.add(n.getUuid());
        }
        synchronized (store.gate) {
            Set<String> sources = new LinkedHashSet<>();
            for (CommunityEdge e : store.communityEdges.values()) {
                if (nodeUuids.contains(e.getTargetNodeUuid()) && store.entities.containsKey(e.getTargetNodeUuid())) {
                    sources.add(e.getSourceNodeUuid());
                }
            }
            List<CommunityNode> found = new ArrayList<>();
            for (String uuid : sources) {
                CommunityNode c = store.communities.get(uuid);
                if (c != null) {
                    found.add(c);
                }
            }
            found.sort(Comparator.comparing(CommunityNode::getUuid));
            List<CommunityNode> result = new ArrayList<>(found.size());
            for (CommunityNode c : found) {
                result.add(RecordCopies.copy(c, false));
            }
            return result;
        }
    }

    @Override
    public List<CommunityNode> getNeighborCommunities(String entityUuid) {
        synchronized (store.gate) {
            // One entry per (fact, membership) pair, as upstream's
            // MATCH (c:Community)-[:HAS_MEMBER]->(m:Entity)-[:RELATES_TO]-(n:Entity {uuid: $entity_uuid}).
            List<EntityEdge> facts = new ArrayList<>(store.entityEdges.values());
            facts.sort(Comparator.comparing(EntityEdge::getUuid));
            List<String> neighbours = new ArrayList<>();
            for (EntityEdge edge : facts) {
                if (edge.getSourceNodeUuid().equals(entityUuid)) {
                    neighbours.add(edge.getTargetNodeUuid());
                } else if (edge.getTargetNodeUuid().equals(entityUuid)) {
                    neighbours.add(edge.getSourceNodeUuid());
                }
            }
            neighbours.removeIf(uuid -> !store.entities.containsKey(uuid));

            List<CommunityEdge> memberships = new ArrayList<>(store.communityEdges.values());
            memberships.sort(Comparator.comparing(CommunityEdge::getUuid));
            List<CommunityNode> result = new ArrayList<>();
            for (String neighbour : neighbours) {
                for (CommunityEdge e : memberships) {
                    if (!e.getTargetNodeUuid().equals(neighbour)) {
                        continue;
                    }
                    CommunityNode community = store.communities.get(e.getSourceNodeUuid());
                    if (community != null) {
                        result.add(RecordCopies.copy(community, false));
                    }
                }
            }
            return result;
        }
    }

    @Override
    public Map<String, Integer> countEpisodeMentions(List<String> entityUuids) {
        Objects.requireNonNull(entityUuids, "entityUuids");
        synchronized (store.gate) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (String uuid : entityUuids) {
                counts.put(uuid, 0);
            }
            for (EpisodicEdge e : store.episodicEdges.values()) {
                if (counts.containsKey(e.getTargetNodeUuid()) && store.episodes.containsKey(e.getSourceNodeUuid())) {
                    counts.merge(e.getTargetNodeUuid(), 1, Integer::sum);
                }
            }
            return counts;
        }
    }
}
