// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage. The rules follow graphiti-net's in-memory driver
// (src/GraphitiNet.Core/Driver/InMemory/InMemoryRecordOperations.cs; no upstream counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.tekthar.graphiti.EdgeNotFoundException;
import com.tekthar.graphiti.NodeNotFoundException;
import com.tekthar.graphiti.driver.CommunityEdgeOperations;
import com.tekthar.graphiti.driver.CommunityNodeOperations;
import com.tekthar.graphiti.driver.EntityEdgeOperations;
import com.tekthar.graphiti.driver.EntityNodeOperations;
import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.driver.EpisodicEdgeOperations;
import com.tekthar.graphiti.driver.HasEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NextEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NodeOperations;
import com.tekthar.graphiti.driver.RecordOperations;
import com.tekthar.graphiti.driver.SagaNodeOperations;
import com.tekthar.graphiti.driver.activeobjects.Tables.RecordTable;
import com.tekthar.graphiti.driver.inprocess.JsonValues;
import com.tekthar.graphiti.driver.inprocess.RecordCopies;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.NextEpisodeEdge;
import com.tekthar.graphiti.models.SagaNode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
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

/**
 * Storage operations shared by every record type, and (as nested classes) the operations of each type.
 *
 * @param <R> the record type
 * @param <E> its Active Objects entity
 */
abstract class AoRecordOperations<R, E extends AoRecord> implements RecordOperations<R> {
    protected final AoStore store;
    protected final RecordTable<R, E> table;

    AoRecordOperations(AoStore store, RecordTable<R, E> table) {
        this.store = store;
        this.table = table;
    }

    @Override
    public void save(R item) {
        Objects.requireNonNull(item, "item");
        saveBulk(Collections.singletonList(item));
    }

    @Override
    public void saveBulk(List<R> items) {
        Objects.requireNonNull(items, "items");
        if (items.isEmpty()) {
            return;
        }
        List<R> normalized = new ArrayList<>(items.size());
        for (R item : items) {
            normalized.add(table.normalize(Objects.requireNonNull(item, "item")));
        }
        store.writeVoid(() -> upsert(store, table, normalized));
    }

    /**
     * Replaces the rows of these (normalised) records: deletes any row with their ids, then inserts them. Runs inside
     * the caller's transaction. A later record with the same id wins.
     */
    static <R, E extends AoRecord> void upsert(AoStore store, RecordTable<R, E> table, List<R> records) {
        if (records.isEmpty()) {
            return;
        }
        Map<String, R> byUuid = new LinkedHashMap<>();
        for (R r : records) {
            byUuid.put(table.uuidOf(r), r);
        }
        store.deleteIn(table.type, "UUID", byUuid.keySet());
        List<Map<String, Object>> rows = new ArrayList<>(byUuid.size());
        for (R r : byUuid.values()) {
            rows.add(table.row(r));
        }
        store.insert(table.type, rows);
    }

    @Override
    public void delete(R item) {
        Objects.requireNonNull(item, "item");
        deleteByUuids(Collections.singletonList(table.uuidOf(item)));
    }

    @Override
    public void deleteByUuids(List<String> uuids) {
        Objects.requireNonNull(uuids, "uuids");
        if (uuids.isEmpty()) {
            return;
        }
        store.writeVoid(() -> remove(store, table, uuids));
    }

    /** Deletes records by id and, for nodes, every edge that touches them. Runs inside the caller's transaction. */
    static void remove(AoStore store, RecordTable<?, ?> table, Collection<String> uuids) {
        if (uuids.isEmpty()) {
            return;
        }
        store.deleteIn(table.type, "UUID", uuids);
        if (table.isNode) {
            removeEdgesTouching(store, uuids);
        }
    }

    /** Deletes every edge, of any type, that starts or ends at one of these nodes. */
    static void removeEdgesTouching(AoStore store, Collection<String> nodeUuids) {
        for (RecordTable<?, ?> edges : Tables.EDGE_TABLES) {
            store.deleteIn(edges.type, "SOURCE_UUID", nodeUuids);
            store.deleteIn(edges.type, "TARGET_UUID", nodeUuids);
        }
    }

    @Override
    public R getByUuid(String uuid) {
        Objects.requireNonNull(uuid, "uuid");
        List<E> rows = store.read(() -> store.findByUuids(table.type, table.columns, Collections.singletonList(uuid)));
        if (rows.isEmpty()) {
            throw table.isNode ? new NodeNotFoundException(uuid) : new EdgeNotFoundException(uuid);
        }
        return table.record(rows.get(0), false);
    }

    @Override
    public List<R> getByUuids(List<String> uuids) {
        Objects.requireNonNull(uuids, "uuids");
        if (uuids.isEmpty()) {
            return new ArrayList<>();
        }
        return store.read(() -> inOrder(store.findByUuids(table.type, table.columns, uuids), uuids));
    }

    /** Records for rows, in the order of {@code uuids} (missing ids skipped). */
    protected List<R> inOrder(List<E> rows, Collection<String> uuids) {
        Map<String, E> byUuid = new HashMap<>();
        for (E row : rows) {
            byUuid.put(row.getUuid(), row);
        }
        List<R> result = new ArrayList<>();
        for (String uuid : new LinkedHashSet<>(uuids)) {
            E row = byUuid.get(uuid);
            if (row != null) {
                result.add(table.record(row, false));
            }
        }
        return result;
    }

    @Override
    public List<R> getByGroupIds(List<String> groupIds, Integer limit, String uuidCursor) {
        Objects.requireNonNull(groupIds, "groupIds");
        if (groupIds.isEmpty()) {
            return new ArrayList<>();
        }
        int max = limit == null ? Integer.MAX_VALUE : Math.max(limit, 0);
        if (max == 0) {
            return new ArrayList<>();
        }
        // Page on ids first (ordinal order is applied in Java, whatever the database collation), then load the page.
        List<String> page = store.read(() -> {
            List<String> ids = new ArrayList<>();
            for (E row : store.findByGroups(table.type, "ID, UUID, GROUP_ID", groupIds)) {
                if (uuidCursor == null || uuidCursor.isEmpty() || row.getUuid().compareTo(uuidCursor) < 0) {
                    ids.add(row.getUuid());
                }
            }
            ids.sort(Comparator.reverseOrder());
            return ids.size() > max ? new ArrayList<>(ids.subList(0, max)) : ids;
        });
        if (page.isEmpty()) {
            return new ArrayList<>();
        }
        return store.read(() -> inOrder(store.findByUuids(table.type, table.columns, page), page));
    }

    /** Records for rows, without embeddings. */
    protected List<R> records(Collection<E> rows) {
        List<R> result = new ArrayList<>(rows.size());
        for (E row : rows) {
            result.add(table.record(row, false));
        }
        return result;
    }

    /** Storage operations shared by node types. */
    abstract static class NodeOps<R extends com.tekthar.graphiti.models.Node, E extends AoNode>
            extends AoRecordOperations<R, E> implements NodeOperations<R> {
        NodeOps(AoStore store, RecordTable<R, E> table) {
            super(store, table);
        }

        @Override
        public void deleteByGroupId(String groupId) {
            Objects.requireNonNull(groupId, "groupId");
            store.writeVoid(() -> remove(store, table,
                    AoStore.uuids(store.findByGroups(table.type, "ID, UUID, GROUP_ID",
                            Collections.singletonList(groupId)))));
        }
    }

    /** Storage operations shared by edge types. */
    abstract static class EdgeOps<R extends com.tekthar.graphiti.models.Edge, E extends AoEdge>
            extends AoRecordOperations<R, E> {
        EdgeOps(AoStore store, RecordTable<R, E> table) {
            super(store, table);
        }
    }

    /** The episodes of a saga (inside a transaction): none if the saga does not exist. */
    static List<AoEpisode> sagaEpisodes(AoStore store, String sagaUuid, String columns) {
        if (sagaUuid == null || store.findByUuids(AoSaga.class, "ID, UUID", Collections.singletonList(sagaUuid))
                .isEmpty()) {
            return new ArrayList<>();
        }
        List<AoSagaEpisode> links = store.findIn(AoSagaEpisode.class, Tables.EDGE_COLUMNS, "SOURCE_UUID",
                Collections.singletonList(sagaUuid), AoEdge::getSourceUuid, null);
        Set<String> episodeUuids = new LinkedHashSet<>();
        for (AoSagaEpisode link : AoStore.latest(links)) {
            episodeUuids.add(link.getTargetUuid());
        }
        return store.findByUuids(AoEpisode.class, columns, episodeUuids);
    }

    private static final Comparator<AoEpisode> BY_VALID_AT_THEN_UUID =
            Comparator.comparingLong(AoEpisode::getValidAt).thenComparing(AoEpisode::getUuid);

    static final class EpisodeNodeOps extends NodeOps<EpisodicNode, AoEpisode> implements EpisodeNodeOperations {
        EpisodeNodeOps(AoStore store) {
            super(store, Tables.EPISODES);
        }

        @Override
        public List<EpisodicNode> getByEntityNodeUuid(String entityNodeUuid) {
            return store.read(() -> {
                if (store.findByUuids(AoEntity.class, "ID, UUID", Collections.singletonList(entityNodeUuid))
                        .isEmpty()) {
                    return new ArrayList<EpisodicNode>();
                }
                Set<String> episodeUuids = new LinkedHashSet<>();
                for (AoMention m : store.findIn(AoMention.class, Tables.EDGE_COLUMNS, "TARGET_UUID",
                        Collections.singletonList(entityNodeUuid), AoEdge::getTargetUuid, null)) {
                    episodeUuids.add(m.getSourceUuid());
                }
                List<AoEpisode> episodes = new ArrayList<>(
                        store.findByUuids(AoEpisode.class, table.columns, episodeUuids));
                episodes.sort(BY_VALID_AT_THEN_UUID);
                return records(episodes);
            });
        }

        @Override
        public Map<String, List<String>> getEpisodeUuidsByEntityNodeUuids(List<String> entityNodeUuids) {
            Objects.requireNonNull(entityNodeUuids, "entityNodeUuids");
            Map<String, List<String>> result = new LinkedHashMap<>();
            for (String uuid : entityNodeUuids) {
                result.put(uuid, new ArrayList<>());
            }
            if (result.isEmpty()) {
                return result;
            }
            return store.read(() -> {
                Map<String, String> entityGroups = new HashMap<>();
                for (AoEntity e : store.findByUuids(AoEntity.class, "ID, UUID, GROUP_ID", result.keySet())) {
                    entityGroups.put(e.getUuid(), Columns.text(e.getGroupId()));
                }
                List<AoMention> mentions = AoStore.latest(store.findIn(AoMention.class, Tables.EDGE_COLUMNS,
                        "TARGET_UUID", entityGroups.keySet(), AoEdge::getTargetUuid, null));
                Set<String> episodeUuids = new HashSet<>();
                for (AoMention m : mentions) {
                    episodeUuids.add(m.getSourceUuid());
                }
                Map<String, AoEpisode> episodes = new HashMap<>();
                for (AoEpisode e : store.findByUuids(AoEpisode.class, "ID, UUID, GROUP_ID, VALID_AT", episodeUuids)) {
                    episodes.put(e.getUuid(), e);
                }
                Map<String, Map<String, AoEpisode>> byEntity = new LinkedHashMap<>();
                for (AoMention m : mentions) {
                    AoEpisode episode = episodes.get(m.getSourceUuid());
                    String group = entityGroups.get(m.getTargetUuid());
                    if (episode != null && Columns.text(episode.getGroupId()).equals(group)) {
                        byEntity.computeIfAbsent(m.getTargetUuid(), k -> new LinkedHashMap<>())
                                .putIfAbsent(episode.getUuid(), episode);
                    }
                }
                for (Map.Entry<String, Map<String, AoEpisode>> entry : byEntity.entrySet()) {
                    List<AoEpisode> ordered = new ArrayList<>(entry.getValue().values());
                    ordered.sort(BY_VALID_AT_THEN_UUID);
                    List<String> uuids = new ArrayList<>();
                    for (AoEpisode e : ordered) {
                        uuids.add(e.getUuid());
                    }
                    result.put(entry.getKey(), uuids);
                }
                return result;
            });
        }

        @Override
        public List<EpisodicNode> retrieveEpisodes(OffsetDateTime referenceTime, int lastN, List<String> groupIds,
                EpisodeType source, String saga) {
            Objects.requireNonNull(referenceTime, "referenceTime");
            if (lastN <= 0) {
                return new ArrayList<>();
            }
            long reference = Columns.micros(referenceTime);
            String keyColumns = "ID, UUID, GROUP_ID, CREATED_AT, VALID_AT, SOURCE_TYPE";
            return store.read(() -> {
                List<AoEpisode> candidates;
                if (saga != null) {
                    // As upstream: the saga is looked up in the first group only, so no group ids find nothing.
                    if (groupIds == null || groupIds.isEmpty()) {
                        return new ArrayList<EpisodicNode>();
                    }
                    Set<String> episodeUuids = new LinkedHashSet<>();
                    for (AoSaga s : store.findByGroups(AoSaga.class, "ID, UUID, GROUP_ID, NODE_NAME",
                            Collections.singletonList(groupIds.get(0)))) {
                        if (saga.equals(Columns.text(s.getNodeName()))) {
                            for (AoEpisode e : sagaEpisodes(store, s.getUuid(), keyColumns)) {
                                episodeUuids.add(e.getUuid());
                            }
                        }
                    }
                    candidates = store.findByUuids(AoEpisode.class, keyColumns, episodeUuids);
                } else if (groupIds != null && !groupIds.isEmpty()) {
                    candidates = store.findByGroups(AoEpisode.class, keyColumns, groupIds);
                } else {
                    candidates = AoStore.latest(store.find(AoEpisode.class, keyColumns, "VALID_AT <= ?", reference));
                }

                List<AoEpisode> matching = new ArrayList<>();
                for (AoEpisode e : candidates) {
                    if (e.getValidAt() <= reference
                            && (source == null || source.toStorageName().equals(e.getSourceType()))) {
                        matching.add(e);
                    }
                }
                matching.sort(Comparator.comparingLong(AoEpisode::getValidAt)
                        .thenComparingLong(AoEpisode::getCreatedAt)
                        .thenComparing(AoEpisode::getUuid)
                        .reversed());
                List<String> latest = new ArrayList<>();
                for (AoEpisode e : matching.subList(0, Math.min(lastN, matching.size()))) {
                    latest.add(e.getUuid());
                }
                Collections.reverse(latest);
                return inOrder(store.findByUuids(AoEpisode.class, table.columns, latest), latest);
            });
        }

        @Override
        public List<EpisodicNode> getBySaga(String sagaUuid, OffsetDateTime createdAfter) {
            Long after = Columns.microsOrNull(createdAfter);
            return store.read(() -> {
                List<AoEpisode> matching = new ArrayList<>();
                for (AoEpisode e : sagaEpisodes(store, sagaUuid, table.columns)) {
                    if (after == null || e.getCreatedAt() > after) {
                        matching.add(e);
                    }
                }
                matching.sort(Comparator.comparingLong(AoEpisode::getCreatedAt)
                        .thenComparingLong(AoEpisode::getValidAt)
                        .thenComparing(AoEpisode::getUuid));
                return records(matching);
            });
        }
    }

    static final class EntityNodeOps extends NodeOps<EntityNode, AoEntity> implements EntityNodeOperations {
        EntityNodeOps(AoStore store) {
            super(store, Tables.ENTITIES);
        }

        @Override
        public List<EntityNode> getByNames(List<String> names, List<String> groupIds) {
            Objects.requireNonNull(names, "names");
            Objects.requireNonNull(groupIds, "groupIds");
            Set<String> nameSet = new HashSet<>();
            for (String n : names) {
                if (n != null && !n.isEmpty()) {
                    nameSet.add(n);
                }
            }
            Set<String> groups = new LinkedHashSet<>();
            for (String g : groupIds) {
                if (g != null && !g.isEmpty()) {
                    groups.add(g);
                }
            }
            if (nameSet.isEmpty() || groups.isEmpty()) {
                return new ArrayList<>();
            }
            // Names are unlimited text, which not every database can compare in SQL: match them in Java.
            return store.read(() -> {
                List<String> matching = new ArrayList<>();
                for (AoEntity e : store.findByGroups(AoEntity.class, "ID, UUID, GROUP_ID, NODE_NAME", groups)) {
                    if (nameSet.contains(Columns.text(e.getNodeName()))) {
                        matching.add(e.getUuid());
                    }
                }
                return inOrder(store.findByUuids(AoEntity.class, table.columns, matching), matching);
            });
        }

        @Override
        public List<EntityNode> getByAttributeValues(String groupId, Map<String, Object> attributes,
                List<String> nodeLabels, int limit) {
            Objects.requireNonNull(groupId, "groupId");
            Objects.requireNonNull(attributes, "attributes");
            if (attributes.isEmpty() || limit <= 0) {
                return new ArrayList<>();
            }
            Map<String, Object> wanted = JsonValues.normalize(attributes);
            List<EntityNode> group = store.read(() -> records(
                    store.findByGroups(AoEntity.class, table.columns, Collections.singletonList(groupId))));
            List<EntityNode> matching = new ArrayList<>();
            for (EntityNode n : group) {
                if (nodeLabels != null && !n.getLabels().containsAll(nodeLabels)) {
                    continue;
                }
                boolean all = true;
                for (Map.Entry<String, Object> p : wanted.entrySet()) {
                    if (!n.getAttributes().containsKey(p.getKey())
                            || !JsonValues.jsonEquals(n.getAttributes().get(p.getKey()), p.getValue())) {
                        all = false;
                        break;
                    }
                }
                if (all) {
                    matching.add(n);
                }
            }
            matching.sort(Comparator.comparing(EntityNode::getCreatedAt).thenComparing(EntityNode::getUuid));
            return matching.size() > limit ? new ArrayList<>(matching.subList(0, limit)) : matching;
        }

        @Override
        public void loadEmbeddings(EntityNode node) {
            Objects.requireNonNull(node, "node");
            Map<String, float[]> vectors = embeddings(Collections.singletonList(node.getUuid()));
            if (!vectors.containsKey(node.getUuid())) {
                throw new NodeNotFoundException(node.getUuid());
            }
            node.setNameEmbedding(vectors.get(node.getUuid()));
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityNode> nodes) {
            Objects.requireNonNull(nodes, "nodes");
            List<String> uuids = new ArrayList<>();
            for (EntityNode n : nodes) {
                uuids.add(n.getUuid());
            }
            Map<String, float[]> vectors = embeddings(uuids);
            for (EntityNode n : nodes) {
                if (vectors.containsKey(n.getUuid())) {
                    n.setNameEmbedding(RecordCopies.copyVector(vectors.get(n.getUuid())));
                }
            }
        }

        private Map<String, float[]> embeddings(List<String> uuids) {
            Map<String, float[]> result = new HashMap<>();
            if (uuids.isEmpty()) {
                return result;
            }
            store.read(() -> {
                for (AoEntity e : store.findByUuids(AoEntity.class, "ID, UUID, EMBEDDING", uuids)) {
                    result.put(e.getUuid(), Columns.decodeVector(e.getEmbedding()));
                }
                return null;
            });
            return result;
        }
    }

    static final class CommunityNodeOps extends NodeOps<CommunityNode, AoCommunity>
            implements CommunityNodeOperations {
        CommunityNodeOps(AoStore store) {
            super(store, Tables.COMMUNITIES);
        }

        @Override
        public void loadNameEmbedding(CommunityNode node) {
            Objects.requireNonNull(node, "node");
            List<AoCommunity> rows = store.read(() -> store.findByUuids(AoCommunity.class, "ID, UUID, EMBEDDING",
                    Collections.singletonList(node.getUuid())));
            if (rows.isEmpty()) {
                throw new NodeNotFoundException(node.getUuid());
            }
            node.setNameEmbedding(Columns.decodeVector(rows.get(0).getEmbedding()));
        }
    }

    static final class SagaNodeOps extends NodeOps<SagaNode, AoSaga> implements SagaNodeOperations {
        SagaNodeOps(AoStore store) {
            super(store, Tables.SAGAS);
        }

        @Override
        public SagaNode getByName(String name, String groupId) {
            if (name == null || groupId == null) {
                return null;
            }
            return store.read(() -> {
                AoSaga best = null;
                for (AoSaga s : store.findByGroups(AoSaga.class, table.columns, Collections.singletonList(groupId))) {
                    if (name.equals(Columns.text(s.getNodeName()))
                            && (best == null || s.getCreatedAt() < best.getCreatedAt()
                                    || (s.getCreatedAt() == best.getCreatedAt()
                                            && s.getUuid().compareTo(best.getUuid()) < 0))) {
                        best = s;
                    }
                }
                return best == null ? null : table.record(best, false);
            });
        }

        @Override
        public String getPreviousEpisodeUuid(String sagaUuid, String currentEpisodeUuid) {
            return store.read(() -> {
                List<AoEpisode> others = new ArrayList<>();
                for (AoEpisode e : sagaEpisodes(store, sagaUuid, "ID, UUID, CREATED_AT, VALID_AT")) {
                    if (!e.getUuid().equals(currentEpisodeUuid)) {
                        others.add(e);
                    }
                }
                others.sort(Comparator.comparingLong(AoEpisode::getValidAt)
                        .thenComparingLong(AoEpisode::getCreatedAt)
                        .thenComparing(AoEpisode::getUuid)
                        .reversed());
                return others.isEmpty() ? null : others.get(0).getUuid();
            });
        }
    }

    static final class EpisodicEdgeOps extends EdgeOps<EpisodicEdge, AoMention> implements EpisodicEdgeOperations {
        EpisodicEdgeOps(AoStore store) {
            super(store, Tables.MENTIONS);
        }
    }

    static final class EntityEdgeOps extends EdgeOps<EntityEdge, AoFact> implements EntityEdgeOperations {
        EntityEdgeOps(AoStore store) {
            super(store, Tables.FACTS);
        }

        @Override
        public List<EntityEdge> getBetweenNodes(String sourceNodeUuid, String targetNodeUuid) {
            if (sourceNodeUuid == null || targetNodeUuid == null) {
                return new ArrayList<>();
            }
            return store.read(() -> {
                List<AoFact> matching = new ArrayList<>();
                for (AoFact f : AoStore.latest(store.findIn(AoFact.class, table.columns, "SOURCE_UUID",
                        Collections.singletonList(sourceNodeUuid), AoEdge::getSourceUuid, "TARGET_UUID = ?",
                        targetNodeUuid))) {
                    if (targetNodeUuid.equals(f.getTargetUuid())) {
                        matching.add(f);
                    }
                }
                return sortedRecords(matching);
            });
        }

        @Override
        public List<EntityEdge> getByNodeUuid(String nodeUuid) {
            if (nodeUuid == null) {
                return new ArrayList<>();
            }
            return store.read(() -> sortedRecords(
                    store.findTouching(AoFact.class, table.columns, Collections.singletonList(nodeUuid))));
        }

        private List<EntityEdge> sortedRecords(List<AoFact> rows) {
            List<AoFact> sorted = new ArrayList<>(rows);
            sorted.sort(Comparator.comparing(AoFact::getUuid));
            return records(sorted);
        }

        @Override
        public void loadEmbeddings(EntityEdge edge) {
            Objects.requireNonNull(edge, "edge");
            Map<String, float[]> vectors = embeddings(Collections.singletonList(edge.getUuid()));
            if (!vectors.containsKey(edge.getUuid())) {
                throw new EdgeNotFoundException(edge.getUuid());
            }
            edge.setFactEmbedding(vectors.get(edge.getUuid()));
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityEdge> edges) {
            Objects.requireNonNull(edges, "edges");
            List<String> uuids = new ArrayList<>();
            for (EntityEdge e : edges) {
                uuids.add(e.getUuid());
            }
            Map<String, float[]> vectors = embeddings(uuids);
            for (EntityEdge e : edges) {
                if (vectors.containsKey(e.getUuid())) {
                    e.setFactEmbedding(RecordCopies.copyVector(vectors.get(e.getUuid())));
                }
            }
        }

        private Map<String, float[]> embeddings(List<String> uuids) {
            Map<String, float[]> result = new HashMap<>();
            if (uuids.isEmpty()) {
                return result;
            }
            store.read(() -> {
                for (AoFact f : store.findByUuids(AoFact.class, "ID, UUID, EMBEDDING", uuids)) {
                    result.put(f.getUuid(), Columns.decodeVector(f.getEmbedding()));
                }
                return null;
            });
            return result;
        }
    }

    static final class CommunityEdgeOps extends EdgeOps<CommunityEdge, AoMember> implements CommunityEdgeOperations {
        CommunityEdgeOps(AoStore store) {
            super(store, Tables.MEMBERS);
        }
    }

    static final class HasEpisodeEdgeOps extends EdgeOps<HasEpisodeEdge, AoSagaEpisode>
            implements HasEpisodeEdgeOperations {
        HasEpisodeEdgeOps(AoStore store) {
            super(store, Tables.SAGA_EPISODES);
        }
    }

    static final class NextEpisodeEdgeOps extends EdgeOps<NextEpisodeEdge, AoNextEpisode>
            implements NextEpisodeEdgeOperations {
        NextEpisodeEdgeOps(AoStore store) {
            super(store, Tables.NEXT_EPISODES);
        }
    }
}
