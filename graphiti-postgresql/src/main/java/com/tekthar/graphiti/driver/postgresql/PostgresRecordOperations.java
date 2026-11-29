// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/Operations/RecordOperations.cs (no upstream counterpart):
// EF Core LINQ reads become SQL.

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.EdgeNotFoundException;
import com.tekthar.graphiti.NodeNotFoundException;
import com.tekthar.graphiti.driver.CommunityEdgeOperations;
import com.tekthar.graphiti.driver.EpisodicEdgeOperations;
import com.tekthar.graphiti.driver.HasEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NextEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NodeOperations;
import com.tekthar.graphiti.driver.RecordOperations;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.Edge;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.NextEpisodeEdge;
import com.tekthar.graphiti.models.Node;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * CRUD shared by every record type: upserts through batched {@code INSERT ... ON CONFLICT}, reads that never select
 * embeddings, deletes in one transaction.
 */
abstract class PostgresRecordOperations<T> implements RecordOperations<T> {
    protected final DriverCore core;
    protected final String table;

    PostgresRecordOperations(DriverCore core, String table) {
        this.core = core;
        this.table = table;
    }

    protected abstract boolean isNode();

    protected abstract String uuidOf(T item);

    /** The column list read by {@link #read}, for table alias {@code a}. */
    protected abstract String columns(String a);

    protected abstract T read(ResultSet row) throws SQLException;

    /** Upserts on an open connection (and its transaction). */
    abstract void upsert(Connection connection, List<T> items) throws SQLException;

    /** The quoted, schema-qualified table. */
    protected String qualifiedTable() {
        return core.names().table(table);
    }

    @Override
    public void save(T item) {
        Objects.requireNonNull(item, "item");
        saveBulk(Collections.singletonList(item));
    }

    @Override
    public void saveBulk(List<T> items) {
        Objects.requireNonNull(items, "items");
        if (items.isEmpty()) {
            return;
        }
        core.inTransaction(c -> {
            upsert(c, items);
            return null;
        });
    }

    @Override
    public void delete(T item) {
        Objects.requireNonNull(item, "item");
        deleteByUuids(Collections.singletonList(uuidOf(item)));
    }

    @Override
    public void deleteByUuids(List<String> uuids) {
        Objects.requireNonNull(uuids, "uuids");
        if (uuids.isEmpty()) {
            return;
        }
        core.inTransaction(c -> {
            if (isNode()) {
                core.deleteNodes(c, table, uuids);
            } else {
                core.deleteEdges(c, table, uuids);
            }
            return null;
        });
    }

    @Override
    public T getByUuid(String uuid) {
        Objects.requireNonNull(uuid, "uuid");
        List<T> found = getByUuids(Collections.singletonList(uuid));
        if (found.isEmpty()) {
            throw isNode() ? new NodeNotFoundException(uuid) : new EdgeNotFoundException(uuid);
        }
        return found.get(0);
    }

    @Override
    public List<T> getByUuids(List<String> uuids) {
        Objects.requireNonNull(uuids, "uuids");
        if (uuids.isEmpty()) {
            return new ArrayList<>();
        }
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(uuids));
        List<T> rows = list("t.uuid = ANY(?)", "", Param.textArray(ids));
        // In the order asked for.
        Map<String, T> byUuid = new LinkedHashMap<>();
        for (T row : rows) {
            byUuid.put(uuidOf(row), row);
        }
        List<T> result = new ArrayList<>(rows.size());
        for (String id : ids) {
            T row = byUuid.get(id);
            if (row != null) {
                result.add(row);
            }
        }
        return result;
    }

    @Override
    public List<T> getByGroupIds(List<String> groupIds, Integer limit, String uuidCursor) {
        Objects.requireNonNull(groupIds, "groupIds");
        if (groupIds.isEmpty() || (limit != null && limit <= 0)) {
            return new ArrayList<>();
        }
        SqlBuilder b = new SqlBuilder();
        b.append("SELECT " + columns("t") + " FROM " + qualifiedTable() + " AS t WHERE t.group_id = ANY(")
                .append(b.textArray(groupIds)).append(")");
        if (uuidCursor != null && !uuidCursor.isEmpty()) {
            // The uuid column uses the "C" collation, so this comparison is ordinal.
            b.append(" AND t.uuid < ").append(b.text(uuidCursor));
        }
        b.append(" ORDER BY t.uuid DESC");
        if (limit != null) {
            b.append(" LIMIT ").append(b.intValue(limit));
        }
        return core.withConnection(c -> Jdbc.query(c, b, this::read));
    }

    /** Rows of this table (alias {@code t}) matching {@code where}, then {@code orderBy} (may be empty). */
    protected List<T> list(String where, String orderBy, Param... params) {
        String sql = "SELECT " + columns("t") + " FROM " + qualifiedTable() + " AS t WHERE " + where
                + (orderBy.isEmpty() ? "" : " ORDER BY " + orderBy);
        return core.withConnection(c -> Jdbc.query(c, sql, this::read, params));
    }

    /** Node CRUD: deletes cascade to every edge touching the node. */
    abstract static class Nodes<T extends Node> extends PostgresRecordOperations<T> implements NodeOperations<T> {
        Nodes(DriverCore core, String table) {
            super(core, table);
        }

        @Override
        protected boolean isNode() {
            return true;
        }

        @Override
        protected String uuidOf(T item) {
            return item.getUuid();
        }

        @Override
        public void deleteByGroupId(String groupId) {
            Objects.requireNonNull(groupId, "groupId");
            core.inTransaction(c -> {
                core.deleteNodesByGroup(c, table, Collections.singletonList(groupId));
                return null;
            });
        }
    }

    /** Edge CRUD for one edge table. */
    abstract static class Edges<E extends Edge> extends PostgresRecordOperations<E> {
        Edges(DriverCore core, String table) {
            super(core, table);
        }

        @Override
        protected boolean isNode() {
            return false;
        }

        @Override
        protected String uuidOf(E item) {
            return item.getUuid();
        }
    }

    /** An edge table with no columns beyond the common ones. */
    static class PlainEdges<E extends Edge> extends Edges<E> {
        private final RecordMapper.EdgeFactory<E> factory;

        PlainEdges(DriverCore core, String table, RecordMapper.EdgeFactory<E> factory) {
            super(core, table);
            this.factory = factory;
        }

        @Override
        protected String columns(String a) {
            return RecordMapper.plainEdgeColumns(a);
        }

        @Override
        protected E read(ResultSet row) throws SQLException {
            return RecordMapper.readPlainEdge(row, factory);
        }

        @Override
        void upsert(Connection connection, List<E> items) throws SQLException {
            core.upsertPlainEdges(connection, table, items);
        }
    }

    static final class EpisodicEdges extends PlainEdges<EpisodicEdge> implements EpisodicEdgeOperations {
        EpisodicEdges(DriverCore core) {
            super(core, SqlNames.EPISODIC_EDGES, RecordMapper.EPISODIC_EDGE);
        }
    }

    static final class CommunityEdges extends PlainEdges<CommunityEdge> implements CommunityEdgeOperations {
        CommunityEdges(DriverCore core) {
            super(core, SqlNames.COMMUNITY_EDGES, RecordMapper.COMMUNITY_EDGE);
        }
    }

    static final class HasEpisodeEdges extends PlainEdges<HasEpisodeEdge> implements HasEpisodeEdgeOperations {
        HasEpisodeEdges(DriverCore core) {
            super(core, SqlNames.HAS_EPISODE_EDGES, RecordMapper.HAS_EPISODE_EDGE);
        }
    }

    static final class NextEpisodeEdges extends PlainEdges<NextEpisodeEdge> implements NextEpisodeEdgeOperations {
        NextEpisodeEdges(DriverCore core) {
            super(core, SqlNames.NEXT_EPISODE_EDGES, RecordMapper.NEXT_EPISODE_EDGE);
        }
    }
}
