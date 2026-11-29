// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/neo4j/operations/episode_node_ops.py, entity_node_ops.py, community_node_ops.py,
// saga_node_ops.py and entity_edge_ops.py (Graphiti v0.31.2), by way of graphiti-net's
// src/GraphitiNet.PostgreSql/Operations/NodeOperations.cs: Cypher becomes SQL.

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.EdgeNotFoundException;
import com.tekthar.graphiti.NodeNotFoundException;
import com.tekthar.graphiti.driver.CommunityNodeOperations;
import com.tekthar.graphiti.driver.EntityEdgeOperations;
import com.tekthar.graphiti.driver.EntityNodeOperations;
import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.driver.SagaNodeOperations;
import com.tekthar.graphiti.driver.inprocess.JsonValues;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.SagaNode;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The node and fact storage operations. */
final class PostgresNodeOperations {
    private PostgresNodeOperations() {
    }

    /** Episode storage. */
    static final class Episodes extends PostgresRecordOperations.Nodes<EpisodicNode>
            implements EpisodeNodeOperations {
        Episodes(DriverCore core) {
            super(core, SqlNames.EPISODES);
        }

        @Override
        protected String columns(String a) {
            return RecordMapper.episodeColumns(a);
        }

        @Override
        protected EpisodicNode read(ResultSet row) throws SQLException {
            return RecordMapper.readEpisode(row);
        }

        @Override
        void upsert(Connection connection, List<EpisodicNode> items) throws SQLException {
            core.upsertEpisodes(connection, items);
        }

        @Override
        public List<EpisodicNode> getByEntityNodeUuid(String entityNodeUuid) {
            Objects.requireNonNull(entityNodeUuid, "entityNodeUuid");
            SqlNames n = core.names();
            return list("EXISTS (SELECT 1 FROM " + n.table(SqlNames.EPISODIC_EDGES) + " m JOIN "
                    + n.table(SqlNames.ENTITIES) + " en ON en.uuid = m.target_node_uuid "
                    + "WHERE m.source_node_uuid = t.uuid AND m.target_node_uuid = ?)",
                    "t.valid_at, t.uuid", Param.text(entityNodeUuid));
        }

        @Override
        public Map<String, List<String>> getEpisodeUuidsByEntityNodeUuids(List<String> entityNodeUuids) {
            Objects.requireNonNull(entityNodeUuids, "entityNodeUuids");
            List<String> uuids = new ArrayList<>(new LinkedHashSet<>(entityNodeUuids));
            Map<String, List<String>> result = new LinkedHashMap<>();
            for (String uuid : uuids) {
                result.put(uuid, new ArrayList<>());
            }
            if (uuids.isEmpty()) {
                return result;
            }

            SqlNames n = core.names();
            String sql = "SELECT m.target_node_uuid, ep.uuid "
                    + "FROM " + n.table(SqlNames.EPISODIC_EDGES) + " m "
                    + "JOIN " + n.table(SqlNames.ENTITIES) + " en ON en.uuid = m.target_node_uuid "
                    + "JOIN " + n.table(SqlNames.EPISODES) + " ep ON ep.uuid = m.source_node_uuid "
                    + "AND ep.group_id = en.group_id "
                    + "WHERE m.target_node_uuid = ANY(?) "
                    + "GROUP BY m.target_node_uuid, ep.uuid, ep.valid_at ORDER BY m.target_node_uuid, ep.valid_at, ep.uuid";
            List<String[]> rows = core.withConnection(c -> Jdbc.query(c, sql,
                    r -> new String[] {r.getString(1), r.getString(2)}, Param.textArray(uuids)));
            for (String[] row : rows) {
                result.get(row[0]).add(row[1]);
            }
            return result;
        }

        @Override
        public List<EpisodicNode> retrieveEpisodes(OffsetDateTime referenceTime, int lastN, List<String> groupIds,
                EpisodeType source, String saga) {
            Objects.requireNonNull(referenceTime, "referenceTime");
            if (lastN <= 0) {
                return new ArrayList<>();
            }
            // As upstream, an empty group list does not filter; with a saga, the saga is looked up in the first group
            // only, the group ids do not further filter its episodes, and no group ids match nothing.
            List<String> groups = groupIds != null && !groupIds.isEmpty() ? groupIds : null;
            if (saga != null && groups == null) {
                return new ArrayList<>();
            }

            SqlNames n = core.names();
            SqlBuilder b = new SqlBuilder();
            b.append("SELECT " + columns("t") + " FROM " + qualifiedTable() + " AS t WHERE t.valid_at <= ")
                    .append(b.time(referenceTime));
            if (groups != null && saga == null) {
                b.append(" AND t.group_id = ANY(").append(b.textArray(groups)).append(")");
            }
            if (source != null) {
                b.append(" AND t.source = ").append(b.text(source.toStorageName()));
            }
            if (saga != null) {
                b.append(" AND EXISTS (SELECT 1 FROM " + n.table(SqlNames.HAS_EPISODE_EDGES) + " h JOIN "
                        + n.table(SqlNames.SAGAS) + " s ON s.uuid = h.source_node_uuid WHERE h.target_node_uuid = t.uuid "
                        + "AND s.name = ").append(b.text(saga)).append(" AND s.group_id = ")
                        .append(b.text(groups.get(0))).append(")");
            }
            b.append(" ORDER BY t.valid_at DESC, t.created_at DESC, t.uuid DESC LIMIT ").append(b.intValue(lastN));
            List<EpisodicNode> newestFirst = core.withConnection(c -> Jdbc.query(c, b, this::read));
            Collections.reverse(newestFirst);
            return newestFirst;
        }

        @Override
        public List<EpisodicNode> getBySaga(String sagaUuid, OffsetDateTime createdAfter) {
            Objects.requireNonNull(sagaUuid, "sagaUuid");
            String exists = "EXISTS (SELECT 1 FROM " + core.names().table(SqlNames.HAS_EPISODE_EDGES)
                    + " h WHERE h.source_node_uuid = ? AND h.target_node_uuid = t.uuid)";
            String order = "t.created_at, t.valid_at, t.uuid";
            if (createdAfter == null) {
                return list(exists, order, Param.text(sagaUuid));
            }
            return list(exists + " AND t.created_at > ?", order, Param.text(sagaUuid), Param.time(createdAfter));
        }
    }

    /** Entity storage. */
    static final class Entities extends PostgresRecordOperations.Nodes<EntityNode> implements EntityNodeOperations {
        Entities(DriverCore core) {
            super(core, SqlNames.ENTITIES);
        }

        @Override
        protected String columns(String a) {
            return RecordMapper.entityColumns(a);
        }

        @Override
        protected EntityNode read(ResultSet row) throws SQLException {
            return RecordMapper.readEntity(row);
        }

        @Override
        void upsert(Connection connection, List<EntityNode> items) throws SQLException {
            core.upsertEntities(connection, items);
        }

        @Override
        public List<EntityNode> getByNames(List<String> names, List<String> groupIds) {
            Objects.requireNonNull(names, "names");
            Objects.requireNonNull(groupIds, "groupIds");
            List<String> nameList = nonEmptyDistinct(names);
            List<String> groupList = nonEmptyDistinct(groupIds);
            if (nameList.isEmpty() || groupList.isEmpty()) {
                return new ArrayList<>();
            }
            // Exact, case-sensitive match, as upstream's get_by_names; uses the (group_id, name) index.
            return list("t.group_id = ANY(?) AND t.name = ANY(?)", "t.uuid",
                    Param.textArray(groupList), Param.textArray(nameList));
        }

        @Override
        public List<EntityNode> getByAttributeValues(String groupId, Map<String, Object> attributes,
                List<String> nodeLabels, int limit) {
            Objects.requireNonNull(groupId, "groupId");
            Objects.requireNonNull(attributes, "attributes");
            if (attributes.isEmpty() || limit <= 0) {
                return new ArrayList<>();
            }

            // Containment (@>) uses the jsonb_path_ops GIN index; the per-key equality makes nested values match
            // exactly rather than as subsets. jsonb compares numbers by value, so 1 equals 1.0.
            Map<String, Object> wanted = JsonValues.normalize(attributes);
            SqlBuilder b = new SqlBuilder();
            List<String> conditions = new ArrayList<>();
            conditions.add("n.group_id = " + b.text(groupId));
            conditions.add("n.attributes @> " + b.jsonb(JsonValues.toJson(wanted)));
            for (Map.Entry<String, Object> entry : wanted.entrySet()) {
                conditions.add("(n.attributes -> " + b.text(entry.getKey()) + ") = "
                        + b.jsonb(JsonValues.toJson(entry.getValue())));
            }
            if (nodeLabels != null) {
                conditions.add("n.labels @> " + b.textArray(nodeLabels));
            }
            b.append("SELECT " + columns("n") + " FROM " + qualifiedTable() + " AS n WHERE ")
                    .append(String.join(" AND ", conditions))
                    .append(" ORDER BY n.created_at, n.uuid LIMIT ").append(b.intValue(limit));
            return core.withConnection(c -> Jdbc.query(c, b, this::read));
        }

        @Override
        public void loadEmbeddings(EntityNode node) {
            Objects.requireNonNull(node, "node");
            Map<String, float[]> embeddings = EmbeddingLoader.load(core, table, "name_embedding",
                    Collections.singletonList(node.getUuid()));
            if (!embeddings.containsKey(node.getUuid())) {
                throw new NodeNotFoundException(node.getUuid());
            }
            node.setNameEmbedding(embeddings.get(node.getUuid()));
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityNode> nodes) {
            Objects.requireNonNull(nodes, "nodes");
            List<String> uuids = new ArrayList<>();
            for (EntityNode node : nodes) {
                uuids.add(node.getUuid());
            }
            Map<String, float[]> embeddings = EmbeddingLoader.load(core, table, "name_embedding", uuids);
            for (EntityNode node : nodes) {
                if (embeddings.containsKey(node.getUuid())) {
                    node.setNameEmbedding(embeddings.get(node.getUuid()));
                }
            }
        }

        private static List<String> nonEmptyDistinct(List<String> values) {
            List<String> result = new ArrayList<>();
            for (String v : new LinkedHashSet<>(values)) {
                if (v != null && !v.isEmpty()) {
                    result.add(v);
                }
            }
            return result;
        }
    }

    /** Community storage. */
    static final class Communities extends PostgresRecordOperations.Nodes<CommunityNode>
            implements CommunityNodeOperations {
        Communities(DriverCore core) {
            super(core, SqlNames.COMMUNITIES);
        }

        @Override
        protected String columns(String a) {
            return RecordMapper.communityColumns(a);
        }

        @Override
        protected CommunityNode read(ResultSet row) throws SQLException {
            return RecordMapper.readCommunity(row);
        }

        @Override
        void upsert(Connection connection, List<CommunityNode> items) throws SQLException {
            core.upsertCommunities(connection, items);
        }

        @Override
        public void loadNameEmbedding(CommunityNode node) {
            Objects.requireNonNull(node, "node");
            Map<String, float[]> embeddings = EmbeddingLoader.load(core, table, "name_embedding",
                    Collections.singletonList(node.getUuid()));
            if (!embeddings.containsKey(node.getUuid())) {
                throw new NodeNotFoundException(node.getUuid());
            }
            node.setNameEmbedding(embeddings.get(node.getUuid()));
        }
    }

    /** Saga storage. */
    static final class Sagas extends PostgresRecordOperations.Nodes<SagaNode> implements SagaNodeOperations {
        Sagas(DriverCore core) {
            super(core, SqlNames.SAGAS);
        }

        @Override
        protected String columns(String a) {
            return RecordMapper.sagaColumns(a);
        }

        @Override
        protected SagaNode read(ResultSet row) throws SQLException {
            return RecordMapper.readSaga(row);
        }

        @Override
        void upsert(Connection connection, List<SagaNode> items) throws SQLException {
            core.upsertSagas(connection, items);
        }

        @Override
        public SagaNode getByName(String name, String groupId) {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(groupId, "groupId");
            List<SagaNode> found = list("t.name = ? AND t.group_id = ?", "t.created_at, t.uuid LIMIT 1",
                    Param.text(name), Param.text(groupId));
            return found.isEmpty() ? null : found.get(0);
        }

        @Override
        public String getPreviousEpisodeUuid(String sagaUuid, String currentEpisodeUuid) {
            Objects.requireNonNull(sagaUuid, "sagaUuid");
            Objects.requireNonNull(currentEpisodeUuid, "currentEpisodeUuid");
            SqlNames n = core.names();
            String sql = "SELECT e.uuid FROM " + n.table(SqlNames.EPISODES) + " e WHERE e.uuid <> ? AND EXISTS "
                    + "(SELECT 1 FROM " + n.table(SqlNames.HAS_EPISODE_EDGES) + " h WHERE h.source_node_uuid = ? "
                    + "AND h.target_node_uuid = e.uuid) ORDER BY e.valid_at DESC, e.created_at DESC, e.uuid DESC LIMIT 1";
            List<String> found = core.withConnection(c -> Jdbc.query(c, sql, r -> r.getString(1),
                    Param.text(currentEpisodeUuid), Param.text(sagaUuid)));
            return found.isEmpty() ? null : found.get(0);
        }
    }

    /** Fact storage. */
    static final class EntityEdges extends PostgresRecordOperations.Edges<EntityEdge>
            implements EntityEdgeOperations {
        EntityEdges(DriverCore core) {
            super(core, SqlNames.ENTITY_EDGES);
        }

        @Override
        protected String columns(String a) {
            return RecordMapper.entityEdgeColumns(a);
        }

        @Override
        protected EntityEdge read(ResultSet row) throws SQLException {
            return RecordMapper.readEntityEdge(row);
        }

        @Override
        void upsert(Connection connection, List<EntityEdge> items) throws SQLException {
            core.upsertEntityEdges(connection, items);
        }

        @Override
        public List<EntityEdge> getBetweenNodes(String sourceNodeUuid, String targetNodeUuid) {
            Objects.requireNonNull(sourceNodeUuid, "sourceNodeUuid");
            Objects.requireNonNull(targetNodeUuid, "targetNodeUuid");
            return list("t.source_node_uuid = ? AND t.target_node_uuid = ?", "t.uuid",
                    Param.text(sourceNodeUuid), Param.text(targetNodeUuid));
        }

        @Override
        public List<EntityEdge> getByNodeUuid(String nodeUuid) {
            Objects.requireNonNull(nodeUuid, "nodeUuid");
            return list("(t.source_node_uuid = ? OR t.target_node_uuid = ?)", "t.uuid",
                    Param.text(nodeUuid), Param.text(nodeUuid));
        }

        @Override
        public void loadEmbeddings(EntityEdge edge) {
            Objects.requireNonNull(edge, "edge");
            Map<String, float[]> embeddings = EmbeddingLoader.load(core, table, "fact_embedding",
                    Collections.singletonList(edge.getUuid()));
            if (!embeddings.containsKey(edge.getUuid())) {
                throw new EdgeNotFoundException(edge.getUuid());
            }
            edge.setFactEmbedding(embeddings.get(edge.getUuid()));
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityEdge> edges) {
            Objects.requireNonNull(edges, "edges");
            List<String> uuids = new ArrayList<>();
            for (EntityEdge edge : edges) {
                uuids.add(edge.getUuid());
            }
            Map<String, float[]> embeddings = EmbeddingLoader.load(core, table, "fact_embedding", uuids);
            for (EntityEdge edge : edges) {
                if (embeddings.containsKey(edge.getUuid())) {
                    edge.setFactEmbedding(embeddings.get(edge.getUuid()));
                }
            }
        }
    }

    /** Reads embeddings as {@code real[]}, so no pgvector type is needed on the JDBC side. */
    static final class EmbeddingLoader {
        private EmbeddingLoader() {
        }

        static Map<String, float[]> load(DriverCore core, String table, String column, List<String> uuids) {
            if (uuids.isEmpty()) {
                return new HashMap<>();
            }
            String sql = "SELECT uuid, " + column + "::real[] FROM " + core.names().table(table)
                    + " WHERE uuid = ANY(?)";
            List<Object[]> rows = core.withConnection(c -> Jdbc.query(c, sql,
                    r -> new Object[] {r.getString(1), Jdbc.floats(r, 2)}, Param.textArray(uuids)));
            Map<String, float[]> result = new HashMap<>();
            for (Object[] row : rows) {
                result.put((String) row[0], (float[]) row[1]);
            }
            return result;
        }
    }
}
