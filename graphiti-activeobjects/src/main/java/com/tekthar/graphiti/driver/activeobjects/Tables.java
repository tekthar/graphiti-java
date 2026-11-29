// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.tekthar.graphiti.driver.inprocess.RecordCopies;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.Edge;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.NextEpisodeEdge;
import com.tekthar.graphiti.models.Node;
import com.tekthar.graphiti.models.SagaNode;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** How each record type maps to its table: the columns to select, and the conversions both ways. */
final class Tables {
    /** Columns of every table (Active Objects' {@code ID} is needed to tell duplicate rows apart). */
    static final String RECORD_COLUMNS = "ID, UUID, GROUP_ID, CREATED_AT";
    static final String NODE_COLUMNS = RECORD_COLUMNS + ", NODE_NAME, LABELS";
    static final String EDGE_COLUMNS = RECORD_COLUMNS + ", SOURCE_UUID, TARGET_UUID";

    static final RecordTable<EpisodicNode, AoEpisode> EPISODES = new EpisodeTable();
    static final RecordTable<EntityNode, AoEntity> ENTITIES = new EntityTable();
    static final RecordTable<CommunityNode, AoCommunity> COMMUNITIES = new CommunityTable();
    static final RecordTable<SagaNode, AoSaga> SAGAS = new SagaTable();
    static final RecordTable<EntityEdge, AoFact> FACTS = new FactTable();
    static final RecordTable<EpisodicEdge, AoMention> MENTIONS =
            new PlainEdgeTable<EpisodicEdge, AoMention>(AoMention.class) {
                @Override
                EpisodicEdge create(String groupId, String source, String target, OffsetDateTime createdAt) {
                    return new EpisodicEdge(groupId, source, target, createdAt);
                }

                @Override
                EpisodicEdge normalize(EpisodicEdge record) {
                    return RecordCopies.copy(record);
                }
            };
    static final RecordTable<CommunityEdge, AoMember> MEMBERS =
            new PlainEdgeTable<CommunityEdge, AoMember>(AoMember.class) {
                @Override
                CommunityEdge create(String groupId, String source, String target, OffsetDateTime createdAt) {
                    return new CommunityEdge(groupId, source, target, createdAt);
                }

                @Override
                CommunityEdge normalize(CommunityEdge record) {
                    return RecordCopies.copy(record);
                }
            };
    static final RecordTable<HasEpisodeEdge, AoSagaEpisode> SAGA_EPISODES =
            new PlainEdgeTable<HasEpisodeEdge, AoSagaEpisode>(AoSagaEpisode.class) {
                @Override
                HasEpisodeEdge create(String groupId, String source, String target, OffsetDateTime createdAt) {
                    return new HasEpisodeEdge(groupId, source, target, createdAt);
                }

                @Override
                HasEpisodeEdge normalize(HasEpisodeEdge record) {
                    return RecordCopies.copy(record);
                }
            };
    static final RecordTable<NextEpisodeEdge, AoNextEpisode> NEXT_EPISODES =
            new PlainEdgeTable<NextEpisodeEdge, AoNextEpisode>(AoNextEpisode.class) {
                @Override
                NextEpisodeEdge create(String groupId, String source, String target, OffsetDateTime createdAt) {
                    return new NextEpisodeEdge(groupId, source, target, createdAt);
                }

                @Override
                NextEpisodeEdge normalize(NextEpisodeEdge record) {
                    return RecordCopies.copy(record);
                }
            };

    /** The node tables, for deleting the edges of nodes and clearing groups. */
    static final RecordTable<?, ?>[] NODE_TABLES = {EPISODES, ENTITIES, COMMUNITIES, SAGAS};

    /** The edge tables. */
    static final RecordTable<?, ?>[] EDGE_TABLES = {MENTIONS, FACTS, MEMBERS, SAGA_EPISODES, NEXT_EPISODES};

    private Tables() {
    }

    /**
     * One record type's table.
     *
     * @param <R> the record type
     * @param <E> the Active Objects entity
     */
    abstract static class RecordTable<R, E extends AoRecord> {
        final Class<E> type;
        final boolean isNode;
        /** The columns of a get: everything but the embedding. */
        final String columns;
        /** The columns with the embedding, for search and {@code loadEmbeddings}. */
        final String fullColumns;

        RecordTable(Class<E> type, boolean isNode, String columns, boolean hasEmbedding) {
            this.type = type;
            this.isNode = isNode;
            this.columns = columns;
            this.fullColumns = hasEmbedding ? columns + ", EMBEDDING" : columns;
        }

        /** The normalised copy that is stored (UTC times, distinct labels, JSON-shaped values, embedding kept). */
        abstract R normalize(R record);

        abstract String uuidOf(R record);

        abstract String groupOf(R record);

        /** Every column of a normalised record, for an insert. */
        abstract Map<String, Object> row(R record);

        /** The record in a row read with {@link #columns} (or {@link #fullColumns} if {@code withEmbedding}). */
        abstract R record(E row, boolean withEmbedding);
    }

    private abstract static class NodeTable<R extends Node, E extends AoNode> extends RecordTable<R, E> {
        NodeTable(Class<E> type, String columns, boolean hasEmbedding) {
            super(type, true, columns, hasEmbedding);
        }

        @Override
        String uuidOf(R record) {
            return record.getUuid();
        }

        @Override
        String groupOf(R record) {
            return record.getGroupId();
        }

        static Map<String, Object> nodeRow(Node n) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("UUID", n.getUuid());
            row.put("GROUP_ID", n.getGroupId());
            row.put("CREATED_AT", Columns.micros(n.getCreatedAt()));
            row.put("NODE_NAME", n.getName());
            row.put("LABELS", Columns.stringList(n.getLabels()));
            return row;
        }

        static void readNode(AoNode row, Node n) {
            n.setUuid(row.getUuid());
            n.setLabels(Columns.stringList(row.getLabels()));
            n.setCreatedAt(Columns.time(row.getCreatedAt()));
        }
    }

    private static final class EpisodeTable extends NodeTable<EpisodicNode, AoEpisode> {
        EpisodeTable() {
            super(AoEpisode.class,
                    NODE_COLUMNS + ", SOURCE_TYPE, SOURCE_DESCRIPTION, CONTENT, VALID_AT, ENTITY_EDGES, METADATA", false);
        }

        @Override
        EpisodicNode normalize(EpisodicNode record) {
            return RecordCopies.copy(record);
        }

        @Override
        Map<String, Object> row(EpisodicNode n) {
            Map<String, Object> row = nodeRow(n);
            row.put("SOURCE_TYPE", n.getSource().toStorageName());
            row.put("SOURCE_DESCRIPTION", n.getSourceDescription());
            row.put("CONTENT", n.getContent());
            row.put("VALID_AT", Columns.micros(n.getValidAt()));
            row.put("ENTITY_EDGES", Columns.stringList(n.getEntityEdges()));
            row.put("METADATA", Columns.valueMap(n.getEpisodeMetadata()));
            return row;
        }

        @Override
        EpisodicNode record(AoEpisode row, boolean withEmbedding) {
            EpisodicNode n = new EpisodicNode(Columns.text(row.getNodeName()), Columns.text(row.getGroupId()),
                    EpisodeType.fromStorageName(row.getSourceType()), Columns.text(row.getSourceDescription()),
                    Columns.text(row.getContent()), Columns.time(row.getValidAt()));
            readNode(row, n);
            n.setEntityEdges(Columns.stringList(row.getEntityEdges()));
            n.setEpisodeMetadata(Columns.valueMap(row.getMetadata()));
            return n;
        }
    }

    private static final class EntityTable extends NodeTable<EntityNode, AoEntity> {
        EntityTable() {
            super(AoEntity.class, NODE_COLUMNS + ", SUMMARY, ATTRS", true);
        }

        @Override
        EntityNode normalize(EntityNode record) {
            return RecordCopies.copy(record, true);
        }

        @Override
        Map<String, Object> row(EntityNode n) {
            Map<String, Object> row = nodeRow(n);
            row.put("SUMMARY", n.getSummary());
            row.put("ATTRS", Columns.valueMap(n.getAttributes()));
            row.put("EMBEDDING", Columns.encodeVector(n.getNameEmbedding()));
            return row;
        }

        @Override
        EntityNode record(AoEntity row, boolean withEmbedding) {
            EntityNode n = new EntityNode(Columns.text(row.getNodeName()), Columns.text(row.getGroupId()));
            readNode(row, n);
            n.setSummary(Columns.text(row.getSummary()));
            n.setAttributes(Columns.valueMapOrEmpty(row.getAttrs()));
            if (withEmbedding) {
                n.setNameEmbedding(Columns.decodeVector(row.getEmbedding()));
            }
            return n;
        }
    }

    private static final class CommunityTable extends NodeTable<CommunityNode, AoCommunity> {
        CommunityTable() {
            super(AoCommunity.class, NODE_COLUMNS + ", SUMMARY", true);
        }

        @Override
        CommunityNode normalize(CommunityNode record) {
            return RecordCopies.copy(record, true);
        }

        @Override
        Map<String, Object> row(CommunityNode n) {
            Map<String, Object> row = nodeRow(n);
            row.put("SUMMARY", n.getSummary());
            row.put("EMBEDDING", Columns.encodeVector(n.getNameEmbedding()));
            return row;
        }

        @Override
        CommunityNode record(AoCommunity row, boolean withEmbedding) {
            CommunityNode n = new CommunityNode(Columns.text(row.getNodeName()), Columns.text(row.getGroupId()));
            readNode(row, n);
            n.setSummary(Columns.text(row.getSummary()));
            if (withEmbedding) {
                n.setNameEmbedding(Columns.decodeVector(row.getEmbedding()));
            }
            return n;
        }
    }

    private static final class SagaTable extends NodeTable<SagaNode, AoSaga> {
        SagaTable() {
            super(AoSaga.class, NODE_COLUMNS
                    + ", SUMMARY, FIRST_EPISODE_UUID, LAST_EPISODE_UUID, LAST_SUMMARIZED_AT, SUMMARIZED_VALID_AT", false);
        }

        @Override
        SagaNode normalize(SagaNode record) {
            return RecordCopies.copy(record);
        }

        @Override
        Map<String, Object> row(SagaNode n) {
            Map<String, Object> row = nodeRow(n);
            row.put("SUMMARY", n.getSummary());
            row.put("FIRST_EPISODE_UUID", n.getFirstEpisodeUuid());
            row.put("LAST_EPISODE_UUID", n.getLastEpisodeUuid());
            row.put("LAST_SUMMARIZED_AT", Columns.microsOrNull(n.getLastSummarizedAt()));
            row.put("SUMMARIZED_VALID_AT", Columns.microsOrNull(n.getLastSummarizedEpisodeValidAt()));
            return row;
        }

        @Override
        SagaNode record(AoSaga row, boolean withEmbedding) {
            SagaNode n = new SagaNode(Columns.text(row.getNodeName()), Columns.text(row.getGroupId()));
            readNode(row, n);
            n.setSummary(Columns.text(row.getSummary()));
            n.setFirstEpisodeUuid(row.getFirstEpisodeUuid());
            n.setLastEpisodeUuid(row.getLastEpisodeUuid());
            n.setLastSummarizedAt(Columns.timeOrNull(row.getLastSummarizedAt()));
            n.setLastSummarizedEpisodeValidAt(Columns.timeOrNull(row.getSummarizedValidAt()));
            return n;
        }
    }

    private abstract static class EdgeTable<R extends Edge, E extends AoEdge> extends RecordTable<R, E> {
        EdgeTable(Class<E> type, String columns, boolean hasEmbedding) {
            super(type, false, columns, hasEmbedding);
        }

        @Override
        String uuidOf(R record) {
            return record.getUuid();
        }

        @Override
        String groupOf(R record) {
            return record.getGroupId();
        }

        static Map<String, Object> edgeRow(Edge e) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("UUID", e.getUuid());
            row.put("GROUP_ID", e.getGroupId());
            row.put("CREATED_AT", Columns.micros(e.getCreatedAt()));
            row.put("SOURCE_UUID", e.getSourceNodeUuid());
            row.put("TARGET_UUID", e.getTargetNodeUuid());
            return row;
        }
    }

    private abstract static class PlainEdgeTable<R extends Edge, E extends AoEdge> extends EdgeTable<R, E> {
        PlainEdgeTable(Class<E> type) {
            super(type, EDGE_COLUMNS, false);
        }

        abstract R create(String groupId, String source, String target, OffsetDateTime createdAt);

        @Override
        Map<String, Object> row(R record) {
            return edgeRow(record);
        }

        @Override
        R record(E row, boolean withEmbedding) {
            R edge = create(Columns.text(row.getGroupId()), Columns.text(row.getSourceUuid()),
                    Columns.text(row.getTargetUuid()), Columns.time(row.getCreatedAt()));
            edge.setUuid(row.getUuid());
            return edge;
        }
    }

    private static final class FactTable extends EdgeTable<EntityEdge, AoFact> {
        FactTable() {
            super(AoFact.class, EDGE_COLUMNS
                    + ", FACT_NAME, FACT, EPISODES, EXPIRED_AT, VALID_AT, INVALID_AT, REFERENCE_TIME, ATTRS", true);
        }

        @Override
        EntityEdge normalize(EntityEdge record) {
            return RecordCopies.copy(record, true);
        }

        @Override
        Map<String, Object> row(EntityEdge e) {
            Map<String, Object> row = edgeRow(e);
            row.put("FACT_NAME", e.getName());
            row.put("FACT", e.getFact());
            row.put("EMBEDDING", Columns.encodeVector(e.getFactEmbedding()));
            row.put("EPISODES", Columns.stringList(e.getEpisodes()));
            row.put("EXPIRED_AT", Columns.microsOrNull(e.getExpiredAt()));
            row.put("VALID_AT", Columns.microsOrNull(e.getValidAt()));
            row.put("INVALID_AT", Columns.microsOrNull(e.getInvalidAt()));
            row.put("REFERENCE_TIME", Columns.microsOrNull(e.getReferenceTime()));
            row.put("ATTRS", Columns.valueMap(e.getAttributes()));
            return row;
        }

        @Override
        EntityEdge record(AoFact row, boolean withEmbedding) {
            EntityEdge e = new EntityEdge(Columns.text(row.getGroupId()), Columns.text(row.getSourceUuid()),
                    Columns.text(row.getTargetUuid()), Columns.time(row.getCreatedAt()), Columns.text(row.getFactName()),
                    Columns.text(row.getFact()));
            e.setUuid(row.getUuid());
            e.setEpisodes(Columns.stringList(row.getEpisodes()));
            e.setExpiredAt(Columns.timeOrNull(row.getExpiredAt()));
            e.setValidAt(Columns.timeOrNull(row.getValidAt()));
            e.setInvalidAt(Columns.timeOrNull(row.getInvalidAt()));
            e.setReferenceTime(Columns.timeOrNull(row.getReferenceTime()));
            e.setAttributes(Columns.valueMapOrEmpty(row.getAttrs()));
            if (withEmbedding) {
                e.setFactEmbedding(Columns.decodeVector(row.getEmbedding()));
            }
            return e;
        }
    }
}
