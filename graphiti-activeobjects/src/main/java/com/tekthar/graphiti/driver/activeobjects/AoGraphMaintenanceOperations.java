// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage. The rules follow graphiti-net's in-memory driver
// (src/GraphitiNet.Core/Driver/InMemory/InMemoryGraphMaintenanceOperations.cs; no upstream counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.Neighbor;
import com.tekthar.graphiti.driver.activeobjects.Tables.RecordTable;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Clean-up and community helpers over the Active Objects tables. */
final class AoGraphMaintenanceOperations implements GraphMaintenanceOperations {
    private final AoStore store;

    AoGraphMaintenanceOperations(AoStore store) {
        this.store = store;
    }

    @Override
    public void clearData(List<String> groupIds) {
        if (groupIds != null && groupIds.isEmpty()) {
            return;
        }
        store.writeVoid(() -> {
            if (groupIds == null) {
                for (RecordTable<?, ?> table : Tables.NODE_TABLES) {
                    store.deleteAll(table.type);
                }
                for (RecordTable<?, ?> table : Tables.EDGE_TABLES) {
                    store.deleteAll(table.type);
                }
                return;
            }
            for (RecordTable<?, ?> table : Tables.NODE_TABLES) {
                AoRecordOperations.remove(store, table,
                        AoStore.uuids(store.findByGroups(table.type, "ID, UUID, GROUP_ID", groupIds)));
            }
            for (RecordTable<?, ?> table : Tables.EDGE_TABLES) {
                store.deleteIn(table.type, "UUID",
                        AoStore.uuids(store.findByGroups(table.type, "ID, UUID, GROUP_ID", groupIds)));
            }
        });
    }

    /**
     * Active Objects creates and migrates the tables itself, from the {@code <ao>} module of the plugin descriptor
     * (or {@link com.atlassian.activeobjects.external.ActiveObjects#migrate} in tests), so there is nothing to build.
     * With {@code deleteExisting}, every record is deleted; the tables stay.
     */
    @Override
    public void buildIndicesAndConstraints(boolean deleteExisting) {
        if (deleteExisting) {
            clearData(null);
        }
    }

    @Override
    public Map<String, List<Neighbor>> getEntityProjection(String groupId) {
        Objects.requireNonNull(groupId, "groupId");
        return store.read(() -> {
            Map<String, Map<String, Integer>> counts = new LinkedHashMap<>();
            for (AoEntity e : store.findByGroups(AoEntity.class, "ID, UUID, GROUP_ID",
                    Collections.singletonList(groupId))) {
                counts.put(e.getUuid(), new TreeMap<>());
            }
            List<AoFact> facts = new ArrayList<>(
                    store.findTouching(AoFact.class, Tables.EDGE_COLUMNS, counts.keySet()));
            facts.sort(Comparator.comparing(AoFact::getUuid));
            for (AoFact edge : facts) {
                Map<String, Integer> fromSource = counts.get(edge.getSourceUuid());
                Map<String, Integer> fromTarget = counts.get(edge.getTargetUuid());
                if (fromSource == null || fromTarget == null) {
                    continue;
                }
                fromSource.merge(edge.getTargetUuid(), 1, Integer::sum);
                if (!edge.getSourceUuid().equals(edge.getTargetUuid())) {
                    fromTarget.merge(edge.getSourceUuid(), 1, Integer::sum);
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
        });
    }

    @Override
    public List<String> getEntityGroupIds() {
        return store.read(() -> {
            Set<String> groups = new TreeSet<>();
            for (AoEntity e : store.find(AoEntity.class, "ID, UUID, GROUP_ID", null)) {
                groups.add(Columns.text(e.getGroupId()));
            }
            return new ArrayList<>(groups);
        });
    }

    @Override
    public void removeCommunities(List<String> groupIds) {
        store.writeVoid(() -> {
            List<AoCommunity> communities = groupIds == null || groupIds.isEmpty()
                    ? store.findAll(AoCommunity.class, "ID, UUID, GROUP_ID")
                    : store.findByGroups(AoCommunity.class, "ID, UUID, GROUP_ID", groupIds);
            AoRecordOperations.remove(store, Tables.COMMUNITIES, AoStore.uuids(communities));
        });
    }

    @Override
    public List<EntityNode> getMentionedNodes(List<EpisodicNode> episodes) {
        Objects.requireNonNull(episodes, "episodes");
        Set<String> episodeUuids = new LinkedHashSet<>();
        for (EpisodicNode e : episodes) {
            episodeUuids.add(e.getUuid());
        }
        if (episodeUuids.isEmpty()) {
            return new ArrayList<>();
        }
        return store.read(() -> {
            Set<String> existing = AoStore.uuids(store.findByUuids(AoEpisode.class, "ID, UUID", episodeUuids));
            Set<String> targets = new LinkedHashSet<>();
            for (AoMention m : store.findIn(AoMention.class, Tables.EDGE_COLUMNS, "SOURCE_UUID", existing,
                    AoEdge::getSourceUuid, null)) {
                targets.add(m.getTargetUuid());
            }
            List<AoEntity> found = new ArrayList<>(
                    store.findByUuids(AoEntity.class, Tables.ENTITIES.columns, targets));
            found.sort(Comparator.comparing(AoEntity::getUuid));
            List<EntityNode> result = new ArrayList<>(found.size());
            for (AoEntity e : found) {
                result.add(Tables.ENTITIES.record(e, false));
            }
            return result;
        });
    }

    @Override
    public List<CommunityNode> getCommunitiesByNodes(List<EntityNode> nodes) {
        Objects.requireNonNull(nodes, "nodes");
        Set<String> nodeUuids = new LinkedHashSet<>();
        for (EntityNode n : nodes) {
            nodeUuids.add(n.getUuid());
        }
        if (nodeUuids.isEmpty()) {
            return new ArrayList<>();
        }
        return store.read(() -> {
            Set<String> existing = AoStore.uuids(store.findByUuids(AoEntity.class, "ID, UUID", nodeUuids));
            Set<String> sources = new LinkedHashSet<>();
            for (AoMember m : store.findIn(AoMember.class, Tables.EDGE_COLUMNS, "TARGET_UUID", existing,
                    AoEdge::getTargetUuid, null)) {
                sources.add(m.getSourceUuid());
            }
            return communities(sources);
        });
    }

    @Override
    public List<CommunityNode> getNeighborCommunities(String entityUuid) {
        if (entityUuid == null) {
            return new ArrayList<>();
        }
        return store.read(() -> {
            // One entry per (fact, membership) pair, as upstream's
            // MATCH (c:Community)-[:HAS_MEMBER]->(m:Entity)-[:RELATES_TO]-(n:Entity {uuid: $entity_uuid}).
            List<AoFact> facts = new ArrayList<>(store.findTouching(AoFact.class, Tables.EDGE_COLUMNS,
                    Collections.singletonList(entityUuid)));
            facts.sort(Comparator.comparing(AoFact::getUuid));
            List<String> neighbours = new ArrayList<>();
            for (AoFact edge : facts) {
                if (edge.getSourceUuid().equals(entityUuid)) {
                    neighbours.add(edge.getTargetUuid());
                } else if (edge.getTargetUuid().equals(entityUuid)) {
                    neighbours.add(edge.getSourceUuid());
                }
            }
            Set<String> entities = AoStore.uuids(store.findByUuids(AoEntity.class, "ID, UUID", neighbours));
            neighbours.removeIf(uuid -> !entities.contains(uuid));

            List<AoMember> memberships = new ArrayList<>(AoStore.latest(store.findIn(AoMember.class,
                    Tables.EDGE_COLUMNS, "TARGET_UUID", entities, AoEdge::getTargetUuid, null)));
            memberships.sort(Comparator.comparing(AoMember::getUuid));
            Set<String> communityUuids = new HashSet<>();
            for (AoMember m : memberships) {
                communityUuids.add(m.getSourceUuid());
            }
            Map<String, CommunityNode> communities = new HashMap<>();
            for (CommunityNode c : communities(communityUuids)) {
                communities.put(c.getUuid(), c);
            }

            List<CommunityNode> result = new ArrayList<>();
            for (String neighbour : neighbours) {
                for (AoMember m : memberships) {
                    if (!m.getTargetUuid().equals(neighbour)) {
                        continue;
                    }
                    CommunityNode community = communities.get(m.getSourceUuid());
                    if (community != null) {
                        result.add(Tables.COMMUNITIES.normalize(community));
                    }
                }
            }
            return result;
        });
    }

    @Override
    public Map<String, Integer> countEpisodeMentions(List<String> entityUuids) {
        Objects.requireNonNull(entityUuids, "entityUuids");
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String uuid : entityUuids) {
            counts.put(uuid, 0);
        }
        if (counts.isEmpty()) {
            return counts;
        }
        return store.read(() -> {
            List<AoMention> mentions = AoStore.latest(store.findIn(AoMention.class, Tables.EDGE_COLUMNS,
                    "TARGET_UUID", counts.keySet(), AoEdge::getTargetUuid, null));
            Set<String> sources = new HashSet<>();
            for (AoMention m : mentions) {
                sources.add(m.getSourceUuid());
            }
            Set<String> episodes = AoStore.uuids(store.findByUuids(AoEpisode.class, "ID, UUID", sources));
            for (AoMention m : mentions) {
                if (episodes.contains(m.getSourceUuid())) {
                    counts.merge(m.getTargetUuid(), 1, Integer::sum);
                }
            }
            return counts;
        });
    }

    /** The communities with these ids, without embeddings, by id. Called inside a transaction. */
    private List<CommunityNode> communities(Set<String> uuids) {
        List<AoCommunity> found = new ArrayList<>(
                store.findByUuids(AoCommunity.class, Tables.COMMUNITIES.columns, uuids));
        found.sort(Comparator.comparing(AoCommunity::getUuid));
        List<CommunityNode> result = new ArrayList<>(found.size());
        for (AoCommunity c : found) {
            result.add(Tables.COMMUNITIES.record(c, false));
        }
        return result;
    }
}
