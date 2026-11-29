// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemoryRecordOperations.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.inmemory;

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
import com.tekthar.graphiti.driver.inprocess.JsonValues;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Storage operations shared by every record type, and (as nested classes) the operations of each type.
 *
 * @param <T> the record type
 */
abstract class InMemoryRecordOperations<T> implements RecordOperations<T> {
    protected final InMemoryStore store;

    InMemoryRecordOperations(InMemoryStore store) {
        this.store = store;
    }

    /** Where records of this type live. */
    protected abstract Map<String, T> items();

    protected abstract String uuidOf(T item);

    protected abstract String groupOf(T item);

    /** The normalised copy to store. */
    protected abstract T toStored(T item);

    /** The copy to return to callers, without embeddings. */
    protected abstract T toResult(T stored);

    protected abstract RuntimeException notFound(String uuid);

    /** Removes one record (and, for nodes, the edges that touch it). Called with the lock held. */
    protected void remove(String uuid) {
        items().remove(uuid);
    }

    @Override
    public void save(T item) {
        Objects.requireNonNull(item, "item");
        T stored = toStored(item);
        synchronized (store.gate) {
            items().put(uuidOf(stored), stored);
        }
    }

    @Override
    public void saveBulk(List<T> items) {
        Objects.requireNonNull(items, "items");
        List<T> stored = new ArrayList<>(items.size());
        for (T item : items) {
            stored.add(toStored(item));
        }
        synchronized (store.gate) {
            for (T item : stored) {
                items().put(uuidOf(item), item);
            }
        }
    }

    @Override
    public void delete(T item) {
        Objects.requireNonNull(item, "item");
        deleteByUuids(Collections.singletonList(uuidOf(item)));
    }

    @Override
    public void deleteByUuids(List<String> uuids) {
        Objects.requireNonNull(uuids, "uuids");
        synchronized (store.gate) {
            for (String uuid : uuids) {
                remove(uuid);
            }
        }
    }

    @Override
    public T getByUuid(String uuid) {
        Objects.requireNonNull(uuid, "uuid");
        synchronized (store.gate) {
            T stored = items().get(uuid);
            if (stored == null) {
                throw notFound(uuid);
            }
            return toResult(stored);
        }
    }

    @Override
    public List<T> getByUuids(List<String> uuids) {
        Objects.requireNonNull(uuids, "uuids");
        synchronized (store.gate) {
            List<T> result = new ArrayList<>();
            for (String uuid : new LinkedHashSet<>(uuids)) {
                T stored = items().get(uuid);
                if (stored != null) {
                    result.add(toResult(stored));
                }
            }
            return result;
        }
    }

    @Override
    public List<T> getByGroupIds(List<String> groupIds, Integer limit, String uuidCursor) {
        Objects.requireNonNull(groupIds, "groupIds");
        Set<String> groups = new HashSet<>(groupIds);
        synchronized (store.gate) {
            List<T> matching = new ArrayList<>();
            for (T item : items().values()) {
                if (groups.contains(groupOf(item))
                        && (uuidCursor == null || uuidCursor.isEmpty() || uuidOf(item).compareTo(uuidCursor) < 0)) {
                    matching.add(item);
                }
            }
            matching.sort(Comparator.comparing(this::uuidOf, Comparator.reverseOrder()));
            int max = limit == null ? matching.size() : Math.max(limit, 0);
            List<T> result = new ArrayList<>();
            for (T item : matching) {
                if (result.size() >= max) {
                    break;
                }
                result.add(toResult(item));
            }
            return result;
        }
    }

    /** Runs {@code read} under the lock. */
    protected <R> R read(Supplier<R> read) {
        synchronized (store.gate) {
            return read.get();
        }
    }

    /** Storage operations shared by node types. */
    abstract static class NodeOps<T extends Node> extends InMemoryRecordOperations<T> implements NodeOperations<T> {
        NodeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected String uuidOf(T item) {
            return item.getUuid();
        }

        @Override
        protected String groupOf(T item) {
            return item.getGroupId();
        }

        @Override
        protected RuntimeException notFound(String uuid) {
            return new NodeNotFoundException(uuid);
        }

        @Override
        protected void remove(String uuid) {
            store.removeNode(items(), uuid);
        }

        @Override
        public void deleteByGroupId(String groupId) {
            Objects.requireNonNull(groupId, "groupId");
            synchronized (store.gate) {
                store.removeNodesInGroups(items(), Collections.singleton(groupId));
            }
        }
    }

    /** Storage operations shared by edge types. */
    abstract static class EdgeOps<T extends Edge> extends InMemoryRecordOperations<T> {
        EdgeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected String uuidOf(T item) {
            return item.getUuid();
        }

        @Override
        protected String groupOf(T item) {
            return item.getGroupId();
        }

        @Override
        protected RuntimeException notFound(String uuid) {
            return new EdgeNotFoundException(uuid);
        }
    }

    static final class EpisodeNodeOps extends NodeOps<EpisodicNode> implements EpisodeNodeOperations {
        private static final Comparator<EpisodicNode> BY_VALID_AT_THEN_UUID =
                Comparator.comparing(EpisodicNode::getValidAt).thenComparing(EpisodicNode::getUuid);

        EpisodeNodeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, EpisodicNode> items() {
            return store.episodes;
        }

        @Override
        protected EpisodicNode toStored(EpisodicNode item) {
            return RecordCopies.copy(item);
        }

        @Override
        protected EpisodicNode toResult(EpisodicNode stored) {
            return RecordCopies.copy(stored);
        }

        @Override
        public List<EpisodicNode> getByEntityNodeUuid(String entityNodeUuid) {
            return read(() -> {
                Set<String> episodeUuids = new LinkedHashSet<>();
                for (EpisodicEdge e : store.episodicEdges.values()) {
                    if (e.getTargetNodeUuid().equals(entityNodeUuid)
                            && store.entities.containsKey(e.getTargetNodeUuid())) {
                        episodeUuids.add(e.getSourceNodeUuid());
                    }
                }
                List<EpisodicNode> found = new ArrayList<>();
                for (String uuid : episodeUuids) {
                    EpisodicNode episode = store.episodes.get(uuid);
                    if (episode != null) {
                        found.add(episode);
                    }
                }
                found.sort(BY_VALID_AT_THEN_UUID);
                return copies(found);
            });
        }

        @Override
        public Map<String, List<String>> getEpisodeUuidsByEntityNodeUuids(List<String> entityNodeUuids) {
            Objects.requireNonNull(entityNodeUuids, "entityNodeUuids");
            return read(() -> {
                Map<String, List<String>> result = new LinkedHashMap<>();
                for (String uuid : entityNodeUuids) {
                    result.put(uuid, new ArrayList<>());
                }
                Map<String, List<EpisodicEdge>> byTarget = new LinkedHashMap<>();
                for (EpisodicEdge e : store.episodicEdges.values()) {
                    if (result.containsKey(e.getTargetNodeUuid())) {
                        byTarget.computeIfAbsent(e.getTargetNodeUuid(), k -> new ArrayList<>()).add(e);
                    }
                }
                for (Map.Entry<String, List<EpisodicEdge>> group : byTarget.entrySet()) {
                    EntityNode entity = store.entities.get(group.getKey());
                    if (entity == null) {
                        continue;
                    }
                    Map<String, EpisodicNode> episodes = new LinkedHashMap<>();
                    for (EpisodicEdge e : group.getValue()) {
                        EpisodicNode episode = store.episodes.get(e.getSourceNodeUuid());
                        if (episode != null && episode.getGroupId().equals(entity.getGroupId())) {
                            episodes.putIfAbsent(episode.getUuid(), episode);
                        }
                    }
                    List<EpisodicNode> ordered = new ArrayList<>(episodes.values());
                    ordered.sort(BY_VALID_AT_THEN_UUID);
                    List<String> uuids = new ArrayList<>();
                    for (EpisodicNode episode : ordered) {
                        uuids.add(episode.getUuid());
                    }
                    result.put(group.getKey(), uuids);
                }
                return result;
            });
        }

        @Override
        public List<EpisodicNode> retrieveEpisodes(OffsetDateTime referenceTime, int lastN, List<String> groupIds,
                EpisodeType source, String saga) {
            Objects.requireNonNull(referenceTime, "referenceTime");
            return read(() -> {
                // As upstream: an empty group list does not restrict.
                Set<String> groups = groupIds != null && !groupIds.isEmpty() ? new HashSet<>(groupIds) : null;
                Set<String> sagaEpisodeUuids = null;
                if (saga != null) {
                    // As upstream: the saga is looked up in the first group only, so no group ids find nothing.
                    String sagaGroup = groupIds != null && !groupIds.isEmpty() ? groupIds.get(0) : null;
                    Set<String> sagaUuids = new HashSet<>();
                    for (SagaNode s : store.sagas.values()) {
                        if (s.getName().equals(saga) && s.getGroupId().equals(sagaGroup)) {
                            sagaUuids.add(s.getUuid());
                        }
                    }
                    sagaEpisodeUuids = new HashSet<>();
                    for (HasEpisodeEdge e : store.hasEpisodeEdges.values()) {
                        if (sagaUuids.contains(e.getSourceNodeUuid())) {
                            sagaEpisodeUuids.add(e.getTargetNodeUuid());
                        }
                    }
                }

                List<EpisodicNode> matching = new ArrayList<>();
                for (EpisodicNode e : store.episodes.values()) {
                    if (sagaEpisodeUuids != null && !sagaEpisodeUuids.contains(e.getUuid())) {
                        continue;
                    }
                    if (e.getValidAt().isAfter(referenceTime)) {
                        continue;
                    }
                    if (saga == null && groups != null && !groups.contains(e.getGroupId())) {
                        continue;
                    }
                    if (source != null && e.getSource() != source) {
                        continue;
                    }
                    matching.add(e);
                }
                matching.sort(Comparator.comparing(EpisodicNode::getValidAt)
                        .thenComparing(EpisodicNode::getCreatedAt)
                        .thenComparing(EpisodicNode::getUuid)
                        .reversed());
                List<EpisodicNode> latest = new ArrayList<>(
                        matching.subList(0, Math.min(Math.max(lastN, 0), matching.size())));
                Collections.reverse(latest);
                return copies(latest);
            });
        }

        @Override
        public List<EpisodicNode> getBySaga(String sagaUuid, OffsetDateTime createdAfter) {
            return read(() -> {
                List<EpisodicNode> matching = new ArrayList<>();
                for (EpisodicNode e : sagaEpisodes(store, sagaUuid)) {
                    if (createdAfter == null || e.getCreatedAt().isAfter(createdAfter)) {
                        matching.add(e);
                    }
                }
                matching.sort(Comparator.comparing(EpisodicNode::getCreatedAt)
                        .thenComparing(EpisodicNode::getValidAt)
                        .thenComparing(EpisodicNode::getUuid));
                return copies(matching);
            });
        }

        /** The episodes of a saga (called with the lock held). */
        static List<EpisodicNode> sagaEpisodes(InMemoryStore store, String sagaUuid) {
            List<EpisodicNode> result = new ArrayList<>();
            if (!store.sagas.containsKey(sagaUuid)) {
                return result;
            }
            Set<String> episodeUuids = new LinkedHashSet<>();
            for (HasEpisodeEdge e : store.hasEpisodeEdges.values()) {
                if (e.getSourceNodeUuid().equals(sagaUuid)) {
                    episodeUuids.add(e.getTargetNodeUuid());
                }
            }
            for (String uuid : episodeUuids) {
                EpisodicNode episode = store.episodes.get(uuid);
                if (episode != null) {
                    result.add(episode);
                }
            }
            return result;
        }

        private static List<EpisodicNode> copies(List<EpisodicNode> episodes) {
            List<EpisodicNode> result = new ArrayList<>(episodes.size());
            for (EpisodicNode e : episodes) {
                result.add(RecordCopies.copy(e));
            }
            return result;
        }
    }

    static final class EntityNodeOps extends NodeOps<EntityNode> implements EntityNodeOperations {
        EntityNodeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, EntityNode> items() {
            return store.entities;
        }

        @Override
        protected EntityNode toStored(EntityNode item) {
            return RecordCopies.copy(item, true);
        }

        @Override
        protected EntityNode toResult(EntityNode stored) {
            return RecordCopies.copy(stored, false);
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
            Set<String> groupSet = new HashSet<>();
            for (String g : groupIds) {
                if (g != null && !g.isEmpty()) {
                    groupSet.add(g);
                }
            }
            return read(() -> {
                List<EntityNode> result = new ArrayList<>();
                for (EntityNode n : store.entities.values()) {
                    if (groupSet.contains(n.getGroupId()) && nameSet.contains(n.getName())) {
                        result.add(toResult(n));
                    }
                }
                return result;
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
            return read(() -> {
                List<EntityNode> matching = new ArrayList<>();
                for (EntityNode n : store.entities.values()) {
                    if (!n.getGroupId().equals(groupId)
                            || (nodeLabels != null && !n.getLabels().containsAll(nodeLabels))) {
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
                List<EntityNode> result = new ArrayList<>();
                for (EntityNode n : matching) {
                    if (result.size() >= limit) {
                        break;
                    }
                    result.add(toResult(n));
                }
                return result;
            });
        }

        @Override
        public void loadEmbeddings(EntityNode node) {
            Objects.requireNonNull(node, "node");
            synchronized (store.gate) {
                EntityNode stored = store.entities.get(node.getUuid());
                if (stored == null) {
                    throw new NodeNotFoundException(node.getUuid());
                }
                node.setNameEmbedding(RecordCopies.copyVector(stored.getNameEmbedding()));
            }
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityNode> nodes) {
            Objects.requireNonNull(nodes, "nodes");
            synchronized (store.gate) {
                for (EntityNode node : nodes) {
                    EntityNode stored = store.entities.get(node.getUuid());
                    if (stored != null) {
                        node.setNameEmbedding(RecordCopies.copyVector(stored.getNameEmbedding()));
                    }
                }
            }
        }
    }

    static final class CommunityNodeOps extends NodeOps<CommunityNode> implements CommunityNodeOperations {
        CommunityNodeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, CommunityNode> items() {
            return store.communities;
        }

        @Override
        protected CommunityNode toStored(CommunityNode item) {
            return RecordCopies.copy(item, true);
        }

        @Override
        protected CommunityNode toResult(CommunityNode stored) {
            return RecordCopies.copy(stored, false);
        }

        @Override
        public void loadNameEmbedding(CommunityNode node) {
            Objects.requireNonNull(node, "node");
            synchronized (store.gate) {
                CommunityNode stored = store.communities.get(node.getUuid());
                if (stored == null) {
                    throw new NodeNotFoundException(node.getUuid());
                }
                node.setNameEmbedding(RecordCopies.copyVector(stored.getNameEmbedding()));
            }
        }
    }

    static final class SagaNodeOps extends NodeOps<SagaNode> implements SagaNodeOperations {
        SagaNodeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, SagaNode> items() {
            return store.sagas;
        }

        @Override
        protected SagaNode toStored(SagaNode item) {
            return RecordCopies.copy(item);
        }

        @Override
        protected SagaNode toResult(SagaNode stored) {
            return RecordCopies.copy(stored);
        }

        @Override
        public SagaNode getByName(String name, String groupId) {
            return read(() -> {
                SagaNode best = null;
                for (SagaNode s : store.sagas.values()) {
                    if (s.getName().equals(name) && s.getGroupId().equals(groupId)
                            && (best == null || BY_CREATED_THEN_UUID.compare(s, best) < 0)) {
                        best = s;
                    }
                }
                return best == null ? null : RecordCopies.copy(best);
            });
        }

        private static final Comparator<SagaNode> BY_CREATED_THEN_UUID =
                Comparator.comparing(SagaNode::getCreatedAt).thenComparing(SagaNode::getUuid);

        @Override
        public String getPreviousEpisodeUuid(String sagaUuid, String currentEpisodeUuid) {
            return read(() -> {
                List<EpisodicNode> others = new ArrayList<>();
                for (EpisodicNode e : EpisodeNodeOps.sagaEpisodes(store, sagaUuid)) {
                    if (!e.getUuid().equals(currentEpisodeUuid)) {
                        others.add(e);
                    }
                }
                others.sort(Comparator.comparing(EpisodicNode::getValidAt)
                        .thenComparing(EpisodicNode::getCreatedAt)
                        .thenComparing(EpisodicNode::getUuid)
                        .reversed());
                return others.isEmpty() ? null : others.get(0).getUuid();
            });
        }
    }

    static final class EpisodicEdgeOps extends EdgeOps<EpisodicEdge> implements EpisodicEdgeOperations {
        EpisodicEdgeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, EpisodicEdge> items() {
            return store.episodicEdges;
        }

        @Override
        protected EpisodicEdge toStored(EpisodicEdge item) {
            return RecordCopies.copy(item);
        }

        @Override
        protected EpisodicEdge toResult(EpisodicEdge stored) {
            return RecordCopies.copy(stored);
        }
    }

    static final class EntityEdgeOps extends EdgeOps<EntityEdge> implements EntityEdgeOperations {
        EntityEdgeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, EntityEdge> items() {
            return store.entityEdges;
        }

        @Override
        protected EntityEdge toStored(EntityEdge item) {
            return RecordCopies.copy(item, true);
        }

        @Override
        protected EntityEdge toResult(EntityEdge stored) {
            return RecordCopies.copy(stored, false);
        }

        @Override
        public List<EntityEdge> getBetweenNodes(String sourceNodeUuid, String targetNodeUuid) {
            return read(() -> {
                List<EntityEdge> matching = new ArrayList<>();
                for (EntityEdge e : store.entityEdges.values()) {
                    if (e.getSourceNodeUuid().equals(sourceNodeUuid) && e.getTargetNodeUuid().equals(targetNodeUuid)) {
                        matching.add(e);
                    }
                }
                return sortedResults(matching);
            });
        }

        @Override
        public List<EntityEdge> getByNodeUuid(String nodeUuid) {
            return read(() -> {
                List<EntityEdge> matching = new ArrayList<>();
                for (EntityEdge e : store.entityEdges.values()) {
                    if (e.getSourceNodeUuid().equals(nodeUuid) || e.getTargetNodeUuid().equals(nodeUuid)) {
                        matching.add(e);
                    }
                }
                return sortedResults(matching);
            });
        }

        private List<EntityEdge> sortedResults(List<EntityEdge> edges) {
            edges.sort(Comparator.comparing(EntityEdge::getUuid));
            List<EntityEdge> result = new ArrayList<>(edges.size());
            for (EntityEdge e : edges) {
                result.add(toResult(e));
            }
            return result;
        }

        @Override
        public void loadEmbeddings(EntityEdge edge) {
            Objects.requireNonNull(edge, "edge");
            synchronized (store.gate) {
                EntityEdge stored = store.entityEdges.get(edge.getUuid());
                if (stored == null) {
                    throw new EdgeNotFoundException(edge.getUuid());
                }
                edge.setFactEmbedding(RecordCopies.copyVector(stored.getFactEmbedding()));
            }
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityEdge> edges) {
            Objects.requireNonNull(edges, "edges");
            synchronized (store.gate) {
                for (EntityEdge edge : edges) {
                    EntityEdge stored = store.entityEdges.get(edge.getUuid());
                    if (stored != null) {
                        edge.setFactEmbedding(RecordCopies.copyVector(stored.getFactEmbedding()));
                    }
                }
            }
        }
    }

    static final class CommunityEdgeOps extends EdgeOps<CommunityEdge> implements CommunityEdgeOperations {
        CommunityEdgeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, CommunityEdge> items() {
            return store.communityEdges;
        }

        @Override
        protected CommunityEdge toStored(CommunityEdge item) {
            return RecordCopies.copy(item);
        }

        @Override
        protected CommunityEdge toResult(CommunityEdge stored) {
            return RecordCopies.copy(stored);
        }
    }

    static final class HasEpisodeEdgeOps extends EdgeOps<HasEpisodeEdge> implements HasEpisodeEdgeOperations {
        HasEpisodeEdgeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, HasEpisodeEdge> items() {
            return store.hasEpisodeEdges;
        }

        @Override
        protected HasEpisodeEdge toStored(HasEpisodeEdge item) {
            return RecordCopies.copy(item);
        }

        @Override
        protected HasEpisodeEdge toResult(HasEpisodeEdge stored) {
            return RecordCopies.copy(stored);
        }
    }

    static final class NextEpisodeEdgeOps extends EdgeOps<NextEpisodeEdge> implements NextEpisodeEdgeOperations {
        NextEpisodeEdgeOps(InMemoryStore store) {
            super(store);
        }

        @Override
        protected Map<String, NextEpisodeEdge> items() {
            return store.nextEpisodeEdges;
        }

        @Override
        protected NextEpisodeEdge toStored(NextEpisodeEdge item) {
            return RecordCopies.copy(item);
        }

        @Override
        protected NextEpisodeEdge toResult(NextEpisodeEdge stored) {
            return RecordCopies.copy(stored);
        }
    }
}
