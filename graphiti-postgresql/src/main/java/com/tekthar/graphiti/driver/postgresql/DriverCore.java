// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/Internal/DriverCore.cs (no upstream counterpart): EF Core
// contexts become connections borrowed from the host's DataSource.

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.driver.inprocess.JsonValues;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.Edge;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.SagaNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.sql.DataSource;

/**
 * Shared plumbing for the operations classes: borrowing connections from the host's {@link DataSource}, transactions,
 * and the batched upsert and delete statements.
 *
 * <p>Each operation borrows one connection and returns it (closes it) when done. A connection handed out with
 * auto-commit on is used as is for single statements; writes of several statements, and every operation on a
 * connection handed out with auto-commit off, run in a transaction the driver commits itself.
 */
final class DriverCore {
    private final DataSource dataSource;
    private final PostgresGraphOptions options;
    private final SqlNames names;
    private volatile boolean searchStatisticsChecked;

    DriverCore(DataSource dataSource, PostgresGraphOptions options) {
        this.dataSource = dataSource;
        this.options = options;
        this.names = new SqlNames(options);
    }

    PostgresGraphOptions options() {
        return options;
    }

    SqlNames names() {
        return names;
    }

    // ----- Connections -----

    /** Runs work on a borrowed connection; in a transaction only if the connection is not in auto-commit mode. */
    <R> R withConnection(Jdbc.Work<R> work) {
        return run(work, false, null);
    }

    /** Runs work in one transaction. */
    <R> R inTransaction(Jdbc.Work<R> work) {
        return run(work, true, null);
    }

    /**
     * Runs work in one transaction whose first statement is {@code setTransaction}, for example
     * {@code SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY}. Transaction-local, so the pooled
     * connection's session settings are left alone.
     */
    <R> R inTransaction(String setTransaction, Jdbc.Work<R> work) {
        return run(work, true, setTransaction);
    }

    private <R> R run(Jdbc.Work<R> work, boolean transaction, String setTransaction) {
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            if (autoCommit && !transaction) {
                return work.run(connection);
            }
            if (autoCommit) {
                connection.setAutoCommit(false);
            }
            try {
                if (setTransaction != null) {
                    Jdbc.execute(connection, setTransaction);
                }
                R result = work.run(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException | Error e) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    e.addSuppressed(rollback);
                }
                throw e;
            } finally {
                if (autoCommit) {
                    connection.setAutoCommit(true);
                }
            }
        } catch (SQLException e) {
            throw new PostgresDriverException("PostgreSQL graph operation failed", e);
        }
    }

    // ----- Upserts -----

    /** One row's parameters, in the column order of the upsert statement. */
    interface Row<T> {
        List<Param> params(T item, int index);
    }

    /** Sends one {@code INSERT ... ON CONFLICT (uuid) DO UPDATE} per item, batched per round trip. */
    <T> void upsert(Connection connection, List<T> items, String sql, Row<T> row) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            int pending = 0;
            for (int i = 0; i < items.size(); i++) {
                Jdbc.bind(connection, statement, row.params(items.get(i), i));
                statement.addBatch();
                if (++pending == options.getBulkBatchSize()) {
                    statement.executeBatch();
                    pending = 0;
                }
            }
            if (pending > 0) {
                statement.executeBatch();
            }
        }
    }

    private String upsertSql(String table, String... columns) {
        List<String> placeholders = new ArrayList<>();
        List<String> updates = new ArrayList<>();
        for (int i = 0; i < columns.length; i++) {
            String c = columns[i];
            if (c.endsWith("_embedding")) {
                placeholders.add("CAST(? AS vector)");
            } else if ("text_search_config".equals(c)) {
                placeholders.add("CAST(? AS regconfig)");
            } else if ("search_terms".equals(c) || "attributes".equals(c) || "episode_metadata".equals(c)) {
                placeholders.add("CAST(? AS jsonb)");
            } else {
                placeholders.add("?");
            }
            if (i > 0) {
                updates.add(c + " = EXCLUDED." + c);
            }
        }
        return "INSERT INTO " + names.table(table) + " (" + String.join(", ", columns) + ") VALUES ("
                + String.join(", ", placeholders) + ") ON CONFLICT (uuid) DO UPDATE SET " + String.join(", ", updates);
    }

    /**
     * The items with one entry per id, the last one saved for a repeated id, in the order of those last entries.
     * Saving them gives the same rows as saving every item in order, and a batch never updates one row twice (which
     * a driver that rewrites batches into one multi-row {@code INSERT} would reject).
     */
    static <T> List<T> lastPerUuid(List<T> items, Function<T, String> uuidOf) {
        Map<String, T> last = new LinkedHashMap<>();
        for (T item : items) {
            String uuid = uuidOf.apply(item);
            last.remove(uuid);
            last.put(uuid, item);
        }
        return last.size() == items.size() ? items : new ArrayList<>(last.values());
    }

    void upsertEpisodes(Connection c, List<EpisodicNode> items) throws SQLException {
        List<EpisodicNode> rows = lastPerUuid(items, EpisodicNode::getUuid);
        List<SearchIndex.Document> search = analyze(c, rows, EpisodicNode::getGroupId, SearchIndex::fields);
        upsert(c, rows,
                upsertSql(SqlNames.EPISODES, "uuid", "group_id", "name", "labels", "created_at", "source",
                        "source_description", "content", "valid_at", "entity_edges", "episode_metadata",
                        "text_search_config", "search_terms", "search_keys", "search_lengths"),
                (n, i) -> Arrays.asList(
                        Param.text(n.getUuid()), Param.text(n.getGroupId()), Param.text(n.getName()),
                        Param.textArray(n.getLabels()), Param.time(n.getCreatedAt()),
                        Param.text(n.getSource().toStorageName()), Param.text(n.getSourceDescription()),
                        Param.text(n.getContent()), Param.time(n.getValidAt()), Param.textArray(n.getEntityEdges()),
                        Param.text(n.getEpisodeMetadata() == null ? null : json(n.getEpisodeMetadata())),
                        config(n.getGroupId()), Param.text(search.get(i).terms), Param.textArray(search.get(i).keys),
                        Param.intArray(search.get(i).lengths)));
    }

    void upsertEntities(Connection c, List<EntityNode> items) throws SQLException {
        List<EntityNode> rows = lastPerUuid(items, EntityNode::getUuid);
        List<SearchIndex.Document> search = analyze(c, rows, EntityNode::getGroupId, SearchIndex::fields);
        upsert(c, rows,
                upsertSql(SqlNames.ENTITIES, "uuid", "group_id", "name", "labels", "created_at", "summary",
                        "attributes", "name_embedding", "text_search_config", "search_terms", "search_keys",
                        "search_lengths"),
                (n, i) -> Arrays.asList(
                        // Every entity carries the Entity label, as upstream's Neo4j nodes do.
                        Param.text(n.getUuid()), Param.text(n.getGroupId()), Param.text(n.getName()),
                        Param.textArray(entityLabels(n)), Param.time(n.getCreatedAt()), Param.text(n.getSummary()),
                        Param.text(json(n.getAttributes())), Param.vector(n.getNameEmbedding()),
                        config(n.getGroupId()), Param.text(search.get(i).terms), Param.textArray(search.get(i).keys),
                        Param.intArray(search.get(i).lengths)));
    }

    void upsertCommunities(Connection c, List<CommunityNode> items) throws SQLException {
        List<CommunityNode> rows = lastPerUuid(items, CommunityNode::getUuid);
        List<SearchIndex.Document> search = analyze(c, rows, CommunityNode::getGroupId, SearchIndex::fields);
        upsert(c, rows,
                upsertSql(SqlNames.COMMUNITIES, "uuid", "group_id", "name", "labels", "created_at", "summary",
                        "name_embedding", "text_search_config", "search_terms", "search_keys", "search_lengths"),
                (n, i) -> Arrays.asList(
                        Param.text(n.getUuid()), Param.text(n.getGroupId()), Param.text(n.getName()),
                        Param.textArray(n.getLabels()), Param.time(n.getCreatedAt()), Param.text(n.getSummary()),
                        Param.vector(n.getNameEmbedding()), config(n.getGroupId()), Param.text(search.get(i).terms),
                        Param.textArray(search.get(i).keys), Param.intArray(search.get(i).lengths)));
    }

    void upsertSagas(Connection c, List<SagaNode> items) throws SQLException {
        upsert(c, lastPerUuid(items, SagaNode::getUuid),
                upsertSql(SqlNames.SAGAS, "uuid", "group_id", "name", "labels", "created_at", "summary",
                        "first_episode_uuid", "last_episode_uuid", "last_summarized_at",
                        "last_summarized_episode_valid_at"),
                (n, i) -> Arrays.asList(
                        Param.text(n.getUuid()), Param.text(n.getGroupId()), Param.text(n.getName()),
                        Param.textArray(n.getLabels()), Param.time(n.getCreatedAt()), Param.text(n.getSummary()),
                        Param.text(n.getFirstEpisodeUuid()), Param.text(n.getLastEpisodeUuid()),
                        Param.time(n.getLastSummarizedAt()), Param.time(n.getLastSummarizedEpisodeValidAt())));
    }

    void upsertEntityEdges(Connection c, List<EntityEdge> items) throws SQLException {
        List<EntityEdge> rows = lastPerUuid(items, EntityEdge::getUuid);
        List<SearchIndex.Document> search = analyze(c, rows, EntityEdge::getGroupId, SearchIndex::fields);
        upsert(c, rows,
                upsertSql(SqlNames.ENTITY_EDGES, "uuid", "group_id", "source_node_uuid", "target_node_uuid",
                        "created_at", "name", "fact", "episodes", "expired_at", "valid_at", "invalid_at",
                        "reference_time", "attributes", "fact_embedding", "text_search_config", "search_terms",
                        "search_keys", "search_lengths"),
                (e, i) -> Arrays.asList(
                        Param.text(e.getUuid()), Param.text(e.getGroupId()), Param.text(e.getSourceNodeUuid()),
                        Param.text(e.getTargetNodeUuid()), Param.time(e.getCreatedAt()), Param.text(e.getName()),
                        Param.text(e.getFact()), Param.textArray(e.getEpisodes()), Param.time(e.getExpiredAt()),
                        Param.time(e.getValidAt()), Param.time(e.getInvalidAt()), Param.time(e.getReferenceTime()),
                        Param.text(json(e.getAttributes())), Param.vector(e.getFactEmbedding()),
                        config(e.getGroupId()), Param.text(search.get(i).terms), Param.textArray(search.get(i).keys),
                        Param.intArray(search.get(i).lengths)));
    }

    /** Upserts plain edges (episodic, community, has-episode, next-episode) into a table. */
    <E extends Edge> void upsertPlainEdges(Connection c, String table, List<E> items) throws SQLException {
        upsert(c, lastPerUuid(items, Edge::getUuid),
                upsertSql(table, "uuid", "group_id", "source_node_uuid", "target_node_uuid", "created_at"),
                (e, i) -> Arrays.asList(
                        Param.text(e.getUuid()), Param.text(e.getGroupId()), Param.text(e.getSourceNodeUuid()),
                        Param.text(e.getTargetNodeUuid()), Param.time(e.getCreatedAt())));
    }

    private <T> List<SearchIndex.Document> analyze(Connection connection, List<T> items, Function<T, String> groupOf,
            Function<T, List<String>> fields) throws SQLException {
        List<SearchIndex.Row> rows = new ArrayList<>(items.size());
        for (T item : items) {
            rows.add(new SearchIndex.Row(options.resolveTextSearchConfig(groupOf.apply(item)), fields.apply(item)));
        }
        return SearchIndex.analyze(connection, rows);
    }

    private Param config(String groupId) {
        return Param.text(options.resolveTextSearchConfig(groupId));
    }

    private static List<String> entityLabels(EntityNode node) {
        LinkedHashSet<String> labels = new LinkedHashSet<>();
        if (!node.getLabels().contains("Entity")) {
            labels.add("Entity");
        }
        labels.addAll(node.getLabels());
        return new ArrayList<>(labels);
    }

    /** Attribute and metadata values as JSON text, normalised as the in-memory driver stores them. */
    static String json(Map<String, Object> values) {
        Map<String, Object> normalized = JsonValues.normalize(values);
        return JsonValues.toJson(normalized == null ? new LinkedHashMap<String, Object>() : normalized);
    }

    // ----- Deletes -----

    /**
     * Deletes nodes by id together with every edge that touches them, in every edge table (upstream's
     * {@code DETACH DELETE}). Call in a transaction.
     */
    void deleteNodes(Connection connection, String nodeTable, List<String> uuids) throws SQLException {
        if (uuids.isEmpty()) {
            return;
        }
        for (String edgeTable : SqlNames.EDGE_TABLES) {
            Jdbc.update(connection, "DELETE FROM " + names.table(edgeTable)
                    + " WHERE source_node_uuid = ANY(?) OR target_node_uuid = ANY(?)",
                    Param.textArray(uuids), Param.textArray(uuids));
        }
        Jdbc.update(connection, "DELETE FROM " + names.table(nodeTable) + " WHERE uuid = ANY(?)",
                Param.textArray(uuids));
    }

    /**
     * Deletes every node of a table in some groups (or all groups, if {@code null}), with the edges that touch them.
     * Call in a transaction.
     */
    void deleteNodesByGroup(Connection connection, String nodeTable, List<String> groupIds) throws SQLException {
        String nodes = groupIds == null
                ? "SELECT uuid FROM " + names.table(nodeTable)
                : "SELECT uuid FROM " + names.table(nodeTable) + " WHERE group_id = ANY(?)";
        for (String edgeTable : SqlNames.EDGE_TABLES) {
            String sql = "DELETE FROM " + names.table(edgeTable) + " WHERE source_node_uuid IN (" + nodes + ") "
                    + "OR target_node_uuid IN (" + nodes + ")";
            if (groupIds == null) {
                Jdbc.update(connection, sql);
            } else {
                Jdbc.update(connection, sql, Param.textArray(groupIds), Param.textArray(groupIds));
            }
        }
        if (groupIds == null) {
            Jdbc.update(connection, "DELETE FROM " + names.table(nodeTable));
        } else {
            Jdbc.update(connection, "DELETE FROM " + names.table(nodeTable) + " WHERE group_id = ANY(?)",
                    Param.textArray(groupIds));
        }
    }

    void deleteEdges(Connection connection, String edgeTable, List<String> uuids) throws SQLException {
        if (uuids.isEmpty()) {
            return;
        }
        Jdbc.update(connection, "DELETE FROM " + names.table(edgeTable) + " WHERE uuid = ANY(?)",
                Param.textArray(uuids));
    }

    // ----- Checks -----

    /**
     * Checks once that the triggers keeping the full-text statistics are installed, so ranking never runs on stale
     * statistics silently (a host that manages the schema with migrations must add them).
     */
    void checkSearchStatistics(Connection connection) throws SQLException {
        if (searchStatisticsChecked) {
            return;
        }
        List<String> tables = new ArrayList<>();
        for (String table : SearchIndex.COLUMNS.keySet()) {
            tables.add(names.name(table));
        }
        int installed = Jdbc.query(connection,
                "SELECT count(*)::int FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid "
                        + "JOIN pg_namespace s ON s.oid = c.relnamespace WHERE s.nspname = ? AND c.relname = ANY(?) "
                        + "AND t.tgname LIKE 'graphiti_search_statistics_%'",
                r -> r.getInt(1), Param.text(options.getSchema()), Param.textArray(tables)).get(0);
        if (installed < GraphitiSchemaSql.triggerCount()) {
            throw new IllegalStateException(
                    "Full-text search needs graphiti's search statistics triggers, which are missing from schema \""
                            + options.getSchema() + "\". Call graphOps().buildIndicesAndConstraints(false), or, if "
                            + "you manage the schema with migrations, run GraphitiSchemaSql.searchStatistics(options) "
                            + "(part of GraphitiSchemaSql.createSchema(options)) in a migration.");
        }
        searchStatisticsChecked = true;
    }
}
