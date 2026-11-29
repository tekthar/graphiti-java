// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/neo4j/operations/graph_ops.py (Graphiti v0.31.2), by way of graphiti-net's
// src/GraphitiNet.PostgreSql/Operations/GraphMaintenanceOperations.cs: Cypher becomes SQL, and index creation becomes
// schema creation.

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.Neighbor;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Schema, clean-up and community helpers. */
final class PostgresGraphMaintenanceOperations implements GraphMaintenanceOperations {
    private final DriverCore core;

    PostgresGraphMaintenanceOperations(DriverCore core) {
        this.core = core;
    }

    private SqlNames n() {
        return core.names();
    }

    @Override
    public void clearData(List<String> groupIds) {
        if (groupIds != null && groupIds.isEmpty()) {
            return;
        }
        core.inTransaction(c -> {
            if (groupIds == null) {
                List<String> tables = new ArrayList<>();
                for (String table : SqlNames.ALL_TABLES) {
                    tables.add(n().table(table));
                }
                tables.add(n().table(GraphitiSchemaSql.STATISTICS_TABLE));
                Jdbc.execute(c, "TRUNCATE " + String.join(", ", tables));
                return null;
            }
            // Edges in the groups, then nodes in the groups with every edge touching them.
            for (String edgeTable : SqlNames.EDGE_TABLES) {
                Jdbc.update(c, "DELETE FROM " + n().table(edgeTable) + " WHERE group_id = ANY(?)",
                        Param.textArray(groupIds));
            }
            for (String nodeTable : SqlNames.NODE_TABLES) {
                core.deleteNodesByGroup(c, nodeTable, groupIds);
            }
            return null;
        });
    }

    @Override
    public void buildIndicesAndConstraints(boolean deleteExisting) {
        SchemaBuilder.ensureSchema(core, deleteExisting);
    }

    @Override
    public Map<String, List<Neighbor>> getEntityProjection(String groupId) {
        Objects.requireNonNull(groupId, "groupId");
        String entities = n().table(SqlNames.ENTITIES);
        // Facts between two entities of the group, counted once per direction they can be walked (a self-loop once),
        // as upstream's undirected (n)-[e:RELATES_TO]-(m) match.
        SqlBuilder b = new SqlBuilder();
        String group = b.text(groupId);
        b.append("WITH pair AS (")
                .append("SELECT f.source_node_uuid AS a, f.target_node_uuid AS b FROM " + n().table(SqlNames.ENTITY_EDGES)
                        + " f ")
                .append("JOIN " + entities + " s ON s.uuid = f.source_node_uuid AND s.group_id = " + group + " ")
                .append("JOIN " + entities + " t ON t.uuid = f.target_node_uuid AND t.group_id = " + group + "), ")
                .append("walk AS (SELECT a, b FROM pair UNION ALL SELECT b, a FROM pair WHERE a <> b) ")
                .append("SELECT n.uuid, w.b, count(w.b)::int FROM " + entities + " n LEFT JOIN walk w ON w.a = n.uuid ")
                .append("WHERE n.group_id = " + group + " GROUP BY n.uuid, w.b ORDER BY n.uuid, w.b");
        List<Object[]> rows = core.withConnection(c -> Jdbc.query(c, b,
                r -> new Object[] {r.getString(1), r.getString(2), r.getInt(3)}));
        Map<String, List<Neighbor>> projection = new LinkedHashMap<>();
        for (Object[] row : rows) {
            List<Neighbor> neighbors = projection.computeIfAbsent((String) row[0], k -> new ArrayList<>());
            if (row[1] != null) {
                neighbors.add(new Neighbor((String) row[1], (Integer) row[2]));
            }
        }
        return projection;
    }

    @Override
    public List<String> getEntityGroupIds() {
        return core.withConnection(c -> Jdbc.query(c,
                "SELECT DISTINCT group_id COLLATE \"C\" AS g FROM " + n().table(SqlNames.ENTITIES) + " ORDER BY g",
                r -> r.getString(1)));
    }

    @Override
    public void removeCommunities(List<String> groupIds) {
        core.inTransaction(c -> {
            core.deleteNodesByGroup(c, SqlNames.COMMUNITIES,
                    groupIds != null && !groupIds.isEmpty() ? groupIds : null);
            return null;
        });
    }

    @Override
    public List<EntityNode> getMentionedNodes(List<EpisodicNode> episodes) {
        Objects.requireNonNull(episodes, "episodes");
        if (episodes.isEmpty()) {
            return new ArrayList<>();
        }
        LinkedHashSet<String> distinct = new LinkedHashSet<>();
        for (EpisodicNode e : episodes) {
            distinct.add(e.getUuid());
        }
        List<String> uuids = new ArrayList<>(distinct);
        String sql = "SELECT " + RecordMapper.entityColumns("n") + " FROM " + n().table(SqlNames.ENTITIES) + " n "
                + "WHERE EXISTS (SELECT 1 FROM " + n().table(SqlNames.EPISODIC_EDGES) + " m "
                + "WHERE m.target_node_uuid = n.uuid AND m.source_node_uuid = ANY(?)) ORDER BY n.uuid";
        return core.withConnection(c -> Jdbc.query(c, sql, RecordMapper::readEntity, Param.textArray(uuids)));
    }

    @Override
    public List<CommunityNode> getCommunitiesByNodes(List<EntityNode> nodes) {
        Objects.requireNonNull(nodes, "nodes");
        if (nodes.isEmpty()) {
            return new ArrayList<>();
        }
        LinkedHashSet<String> distinct = new LinkedHashSet<>();
        for (EntityNode node : nodes) {
            distinct.add(node.getUuid());
        }
        List<String> uuids = new ArrayList<>(distinct);
        String sql = "SELECT " + RecordMapper.communityColumns("c") + " FROM " + n().table(SqlNames.COMMUNITIES)
                + " c WHERE EXISTS (SELECT 1 FROM " + n().table(SqlNames.COMMUNITY_EDGES) + " m "
                + "WHERE m.source_node_uuid = c.uuid AND m.target_node_uuid = ANY(?)) ORDER BY c.uuid";
        return core.withConnection(c -> Jdbc.query(c, sql, RecordMapper::readCommunity, Param.textArray(uuids)));
    }

    @Override
    public List<CommunityNode> getNeighborCommunities(String entityUuid) {
        Objects.requireNonNull(entityUuid, "entityUuid");
        String facts = n().table(SqlNames.ENTITY_EDGES);
        // One row per (fact, membership edge) pair, facts in either direction, as upstream's
        // (c)-[:HAS_MEMBER]->(m)-[:RELATES_TO]-(n) match.
        String sql = "SELECT " + RecordMapper.communityColumns("c") + " FROM ("
                + "SELECT f.uuid AS fact, f.target_node_uuid AS member FROM " + facts + " f WHERE f.source_node_uuid = ? "
                + "UNION ALL SELECT f.uuid, f.source_node_uuid FROM " + facts + " f WHERE f.target_node_uuid = ?) AS x "
                + "JOIN " + n().table(SqlNames.COMMUNITY_EDGES) + " ce ON ce.target_node_uuid = x.member "
                + "JOIN " + n().table(SqlNames.COMMUNITIES) + " c ON c.uuid = ce.source_node_uuid ORDER BY c.uuid, x.member";
        return core.withConnection(c -> Jdbc.query(c, sql, RecordMapper::readCommunity,
                Param.text(entityUuid), Param.text(entityUuid)));
    }

    @Override
    public Map<String, Integer> countEpisodeMentions(List<String> entityUuids) {
        Objects.requireNonNull(entityUuids, "entityUuids");
        Map<String, Integer> result = new LinkedHashMap<>();
        for (String uuid : entityUuids) {
            result.put(uuid, 0);
        }
        if (result.isEmpty()) {
            return result;
        }
        List<String> uuids = new ArrayList<>(result.keySet());
        List<Object[]> counts = core.withConnection(c -> Jdbc.query(c,
                "SELECT target_node_uuid, count(*)::int FROM " + n().table(SqlNames.EPISODIC_EDGES)
                        + " WHERE target_node_uuid = ANY(?) GROUP BY target_node_uuid",
                r -> new Object[] {r.getString(1), r.getInt(2)}, Param.textArray(uuids)));
        for (Object[] row : counts) {
            result.put((String) row[0], (Integer) row[1]);
        }
        return result;
    }
}
