// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.List;
import java.util.Map;

/** Schema, clean-up and community helpers. */
public interface GraphMaintenanceOperations {
    /**
     * Deletes every record (nodes, edges, and edges touching those nodes) in these groups, or in the whole graph if
     * {@code null}. An empty list deletes nothing.
     */
    void clearData(List<String> groupIds);

    /** Creates tables and indexes if they do not exist. With {@code deleteExisting}, drops them first. */
    void buildIndicesAndConstraints(boolean deleteExisting);

    /**
     * The entity neighbourhood used for community detection: for each entity in the group, its neighbouring
     * entities in the same group (joined by a fact in either direction) and how many facts join them. Every entity
     * in the group appears as a key, even with no neighbours.
     */
    Map<String, List<Neighbor>> getEntityProjection(String groupId);

    /** The distinct group ids that have at least one entity. */
    List<String> getEntityGroupIds();

    /** Deletes communities (and their membership edges) in these groups, or everywhere if {@code null} or empty. */
    void removeCommunities(List<String> groupIds);

    /** Entities mentioned by any of these episodes, without duplicates. */
    List<EntityNode> getMentionedNodes(List<EpisodicNode> episodes);

    /** Communities that have any of these entities as a member, without duplicates. */
    List<CommunityNode> getCommunitiesByNodes(List<EntityNode> nodes);

    /**
     * Communities whose members are joined to this entity by a fact (in either direction), one entry per (fact,
     * membership edge) pair, as upstream's
     * {@code MATCH (c:Community)-[:HAS_MEMBER]->(m:Entity)-[:RELATES_TO]-(n:Entity {uuid: $entity_uuid})}: a community
     * appears once for every fact between the entity and one of its members. Core picks the most frequent.
     */
    List<CommunityNode> getNeighborCommunities(String entityUuid);

    /**
     * How many episode-to-entity links point at each entity. Every requested id is a key; ids with no mentions (or
     * unknown ids) map to 0.
     */
    Map<String, Integer> countEpisodeMentions(List<String> entityUuids);
}
