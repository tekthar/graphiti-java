// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemoryStore.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.inmemory;

import com.tekthar.graphiti.driver.inprocess.InProcessGraph;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.Edge;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.NextEpisodeEdge;
import com.tekthar.graphiti.models.Node;
import com.tekthar.graphiti.models.SagaNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The in-memory graph. Every access holds {@link #gate}. Stored records are private copies, normalised to UTC and
 * JSON-shaped values; callers only ever see further copies.
 */
final class InMemoryStore implements InProcessGraph {
    /** The one lock every call takes. */
    final Object gate = new Object();

    final Map<String, EpisodicNode> episodes = new LinkedHashMap<>();
    final Map<String, EntityNode> entities = new LinkedHashMap<>();
    final Map<String, CommunityNode> communities = new LinkedHashMap<>();
    final Map<String, SagaNode> sagas = new LinkedHashMap<>();
    final Map<String, EpisodicEdge> episodicEdges = new LinkedHashMap<>();
    final Map<String, EntityEdge> entityEdges = new LinkedHashMap<>();
    final Map<String, CommunityEdge> communityEdges = new LinkedHashMap<>();
    final Map<String, HasEpisodeEdge> hasEpisodeEdges = new LinkedHashMap<>();
    final Map<String, NextEpisodeEdge> nextEpisodeEdges = new LinkedHashMap<>();

    /** Removes every edge, of any type, that starts or ends at {@code nodeUuid}. */
    void removeEdgesTouching(String nodeUuid) {
        removeWhere(episodicEdges, e -> touches(e, nodeUuid));
        removeWhere(entityEdges, e -> touches(e, nodeUuid));
        removeWhere(communityEdges, e -> touches(e, nodeUuid));
        removeWhere(hasEpisodeEdges, e -> touches(e, nodeUuid));
        removeWhere(nextEpisodeEdges, e -> touches(e, nodeUuid));
    }

    /** Removes a node of any type and the edges that touch it. */
    <T extends Node> void removeNode(Map<String, T> nodes, String uuid) {
        if (nodes.remove(uuid) != null) {
            removeEdgesTouching(uuid);
        }
    }

    /** Removes every record ({@code null}), or only the records in {@code groupIds}. */
    void clear(Collection<String> groupIds) {
        if (groupIds == null) {
            episodes.clear();
            entities.clear();
            communities.clear();
            sagas.clear();
            episodicEdges.clear();
            entityEdges.clear();
            communityEdges.clear();
            hasEpisodeEdges.clear();
            nextEpisodeEdges.clear();
            return;
        }

        Set<String> groups = new HashSet<>(groupIds);
        removeNodesInGroups(episodes, groups);
        removeNodesInGroups(entities, groups);
        removeNodesInGroups(communities, groups);
        removeNodesInGroups(sagas, groups);
        removeWhere(episodicEdges, e -> groups.contains(e.getGroupId()));
        removeWhere(entityEdges, e -> groups.contains(e.getGroupId()));
        removeWhere(communityEdges, e -> groups.contains(e.getGroupId()));
        removeWhere(hasEpisodeEdges, e -> groups.contains(e.getGroupId()));
        removeWhere(nextEpisodeEdges, e -> groups.contains(e.getGroupId()));
    }

    /** Removes the nodes in a map that belong to these groups, with the edges that touch them. */
    <T extends Node> void removeNodesInGroups(Map<String, T> nodes, Set<String> groups) {
        List<String> uuids = new ArrayList<>();
        for (T node : nodes.values()) {
            if (groups.contains(node.getGroupId())) {
                uuids.add(node.getUuid());
            }
        }
        for (String uuid : uuids) {
            removeNode(nodes, uuid);
        }
    }

    @Override
    public String nodeGroup(String uuid) {
        Node node = entities.get(uuid);
        if (node == null) {
            node = episodes.get(uuid);
        }
        if (node == null) {
            node = communities.get(uuid);
        }
        if (node == null) {
            node = sagas.get(uuid);
        }
        return node == null ? null : node.getGroupId();
    }

    @Override
    public Collection<EntityNode> entities() {
        return entities.values();
    }

    @Override
    public EntityNode entity(String uuid) {
        return entities.get(uuid);
    }

    @Override
    public Collection<EntityEdge> entityEdges() {
        return entityEdges.values();
    }

    @Override
    public Collection<EpisodicNode> episodes() {
        return episodes.values();
    }

    @Override
    public EpisodicNode episode(String uuid) {
        return episodes.get(uuid);
    }

    @Override
    public Collection<EpisodicEdge> episodicEdges() {
        return episodicEdges.values();
    }

    @Override
    public Collection<CommunityNode> communities() {
        return communities.values();
    }

    private static boolean touches(Edge edge, String nodeUuid) {
        return edge.getSourceNodeUuid().equals(nodeUuid) || edge.getTargetNodeUuid().equals(nodeUuid);
    }

    private static <T> void removeWhere(Map<String, T> items, Predicate<T> predicate) {
        items.values().removeIf(predicate);
    }
}
