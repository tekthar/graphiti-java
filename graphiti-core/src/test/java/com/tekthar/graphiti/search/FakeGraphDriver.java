// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Search/FakeGraphDriver.cs.

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.driver.CommunityEdgeOperations;
import com.tekthar.graphiti.driver.CommunityNodeOperations;
import com.tekthar.graphiti.driver.EntityEdgeOperations;
import com.tekthar.graphiti.driver.EntityNodeOperations;
import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.driver.EpisodicEdgeOperations;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.HasEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.Neighbor;
import com.tekthar.graphiti.driver.NextEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.RecordOperations;
import com.tekthar.graphiti.driver.SagaNodeOperations;
import com.tekthar.graphiti.driver.SearchOperations;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * A hand-written driver for search tests: each search primitive is a settable function (returning nothing by default)
 * and every call is recorded. Members search never uses throw.
 */
final class FakeGraphDriver implements GraphDriver {
    final FakeSearchOperations search = new FakeSearchOperations();
    final FakeGraphOperations graph = new FakeGraphOperations();
    final FakeEntityNodeOperations entityNodes = new FakeEntityNodeOperations();
    final FakeEntityEdgeOperations entityEdges = new FakeEntityEdgeOperations();
    final FakeCommunityNodeOperations communityNodes = new FakeCommunityNodeOperations();
    final FakeEpisodeNodeOperations episodeNodes = new FakeEpisodeNodeOperations();

    @Override
    public String getProvider() {
        return "fake";
    }

    @Override
    public EpisodeNodeOperations episodeNodeOps() {
        return episodeNodes;
    }

    @Override
    public EntityNodeOperations entityNodeOps() {
        return entityNodes;
    }

    @Override
    public CommunityNodeOperations communityNodeOps() {
        return communityNodes;
    }

    @Override
    public SagaNodeOperations sagaNodeOps() {
        throw new UnsupportedOperationException();
    }

    @Override
    public EpisodicEdgeOperations episodicEdgeOps() {
        throw new UnsupportedOperationException();
    }

    @Override
    public EntityEdgeOperations entityEdgeOps() {
        return entityEdges;
    }

    @Override
    public CommunityEdgeOperations communityEdgeOps() {
        throw new UnsupportedOperationException();
    }

    @Override
    public HasEpisodeEdgeOperations hasEpisodeEdgeOps() {
        throw new UnsupportedOperationException();
    }

    @Override
    public NextEpisodeEdgeOperations nextEpisodeEdgeOps() {
        throw new UnsupportedOperationException();
    }

    @Override
    public SearchOperations searchOps() {
        return search;
    }

    @Override
    public GraphMaintenanceOperations graphOps() {
        return graph;
    }

    @Override
    public void addNodesAndEdgesBulk(List<EpisodicNode> episodicNodes, List<EpisodicEdge> episodicEdges,
            List<EntityNode> entityNodes, List<EntityEdge> entityEdges) {
        throw new UnsupportedOperationException();
    }

    /** One recorded driver call. */
    static final class Call {
        final String method;
        final List<Object> args;

        Call(String method, Object... args) {
            this.method = method;
            this.args = Collections.unmodifiableList(Arrays.asList(args));
        }

        Object arg(int i) {
            return args.get(i);
        }
    }

    static final class FakeSearchOperations implements SearchOperations {
        private final List<Call> calls = new ArrayList<>();

        Function<String, List<EntityNode>> nodeFulltext = q -> new ArrayList<>();
        Function<float[], List<EntityNode>> nodeSimilarity = v -> new ArrayList<>();
        Function<List<String>, List<EntityNode>> nodeBfs = o -> new ArrayList<>();
        Function<String, List<EntityEdge>> edgeFulltext = q -> new ArrayList<>();
        Function<float[], List<EntityEdge>> edgeSimilarity = v -> new ArrayList<>();
        Function<List<String>, List<EntityEdge>> edgeBfs = o -> new ArrayList<>();
        Function<String, List<EpisodicNode>> episodeFulltext = q -> new ArrayList<>();
        Function<String, List<CommunityNode>> communityFulltext = q -> new ArrayList<>();
        Function<float[], List<CommunityNode>> communitySimilarity = v -> new ArrayList<>();

        /** Edges joining entities, for {@link #getConnectedNodeUuids}. */
        final Set<List<String>> connections = new HashSet<>();

        void connect(String a, String b) {
            connections.add(Arrays.asList(a, b));
        }

        List<Call> calls() {
            synchronized (calls) {
                return new ArrayList<>(calls);
            }
        }

        long callCount(String method) {
            return calls().stream().filter(c -> c.method.equals(method)).count();
        }

        Call single(String method) {
            List<Call> found = new ArrayList<>();
            for (Call call : calls()) {
                if (call.method.equals(method)) {
                    found.add(call);
                }
            }
            if (found.size() != 1) {
                throw new AssertionError("expected one call to " + method + ", got " + found.size());
            }
            return found.get(0);
        }

        @Override
        public List<EntityNode> nodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
                int limit) {
            record("nodeFulltextSearch", query, searchFilter, groupIds, limit);
            return nodeFulltext.apply(query);
        }

        @Override
        public List<EntityNode> nodeSimilaritySearch(float[] searchVector, SearchFilters searchFilter,
                List<String> groupIds, int limit, double minScore) {
            record("nodeSimilaritySearch", searchVector, searchFilter, groupIds, limit, minScore);
            return nodeSimilarity.apply(searchVector);
        }

        @Override
        public List<EntityNode> nodeBfsSearch(List<String> originUuids, SearchFilters searchFilter, int maxDepth,
                List<String> groupIds, int limit) {
            record("nodeBfsSearch", originUuids, searchFilter, maxDepth, groupIds, limit);
            return nodeBfs.apply(originUuids);
        }

        @Override
        public List<EntityEdge> edgeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
                int limit) {
            record("edgeFulltextSearch", query, searchFilter, groupIds, limit);
            return edgeFulltext.apply(query);
        }

        @Override
        public List<EntityEdge> edgeSimilaritySearch(float[] searchVector, String sourceNodeUuid,
                String targetNodeUuid, SearchFilters searchFilter, List<String> groupIds, int limit,
                double minScore) {
            record("edgeSimilaritySearch", searchVector, searchFilter, groupIds, limit, minScore);
            return edgeSimilarity.apply(searchVector);
        }

        @Override
        public List<EntityEdge> edgeBfsSearch(List<String> originUuids, int maxDepth, SearchFilters searchFilter,
                List<String> groupIds, int limit) {
            record("edgeBfsSearch", originUuids, maxDepth, searchFilter, groupIds, limit);
            return edgeBfs.apply(originUuids);
        }

        @Override
        public List<EpisodicNode> episodeFulltextSearch(String query, SearchFilters searchFilter,
                List<String> groupIds, int limit) {
            record("episodeFulltextSearch", query, searchFilter, groupIds, limit);
            return episodeFulltext.apply(query);
        }

        @Override
        public List<CommunityNode> communityFulltextSearch(String query, List<String> groupIds, int limit) {
            record("communityFulltextSearch", query, groupIds, limit);
            return communityFulltext.apply(query);
        }

        @Override
        public List<CommunityNode> communitySimilaritySearch(float[] searchVector, List<String> groupIds, int limit,
                double minScore) {
            record("communitySimilaritySearch", searchVector, groupIds, limit, minScore);
            return communitySimilarity.apply(searchVector);
        }

        @Override
        public Set<String> getConnectedNodeUuids(String centerNodeUuid, List<String> candidateUuids) {
            record("getConnectedNodeUuids", centerNodeUuid, candidateUuids);
            Set<String> connected = new LinkedHashSet<>();
            for (String uuid : candidateUuids) {
                if (connections.contains(Arrays.asList(centerNodeUuid, uuid))
                        || connections.contains(Arrays.asList(uuid, centerNodeUuid))) {
                    connected.add(uuid);
                }
            }
            return connected;
        }

        private void record(String method, Object... args) {
            synchronized (calls) {
                calls.add(new Call(method, args));
            }
        }
    }

    static final class FakeGraphOperations implements GraphMaintenanceOperations {
        final Map<String, Integer> mentionCounts = new HashMap<>();
        final List<List<String>> countEpisodeMentionsCalls = new ArrayList<>();
        Function<List<EpisodicNode>, List<EntityNode>> mentionedNodes = e -> new ArrayList<>();
        Function<List<EntityNode>, List<CommunityNode>> communitiesByNodes = n -> new ArrayList<>();

        @Override
        public Map<String, Integer> countEpisodeMentions(List<String> entityUuids) {
            countEpisodeMentionsCalls.add(entityUuids);
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (String uuid : entityUuids) {
                counts.put(uuid, mentionCounts.getOrDefault(uuid, 0));
            }
            return counts;
        }

        @Override
        public List<EntityNode> getMentionedNodes(List<EpisodicNode> episodes) {
            return mentionedNodes.apply(episodes);
        }

        @Override
        public List<CommunityNode> getCommunitiesByNodes(List<EntityNode> nodes) {
            return communitiesByNodes.apply(nodes);
        }

        @Override
        public void clearData(List<String> groupIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void buildIndicesAndConstraints(boolean deleteExisting) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, List<Neighbor>> getEntityProjection(String groupId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<String> getEntityGroupIds() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void removeCommunities(List<String> groupIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<CommunityNode> getNeighborCommunities(String entityUuid) {
            throw new UnsupportedOperationException();
        }
    }

    /** Record operations that throw unless overridden. */
    abstract static class ThrowingRecordOperations<T> implements RecordOperations<T> {
        @Override
        public void save(T item) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void saveBulk(List<T> items) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(T item) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deleteByUuids(List<String> uuids) {
            throw new UnsupportedOperationException();
        }

        @Override
        public T getByUuid(String uuid) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<T> getByUuids(List<String> uuids) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<T> getByGroupIds(List<String> groupIds, Integer limit, String uuidCursor) {
            throw new UnsupportedOperationException();
        }

        public void deleteByGroupId(String groupId) {
            throw new UnsupportedOperationException();
        }
    }

    static final class FakeEntityNodeOperations extends ThrowingRecordOperations<EntityNode>
            implements EntityNodeOperations {
        final Map<String, float[]> embeddings = new HashMap<>();

        @Override
        public void loadEmbeddings(EntityNode node) {
            node.setNameEmbedding(embeddings.get(node.getUuid()));
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityNode> nodes) {
            for (EntityNode node : nodes) {
                loadEmbeddings(node);
            }
        }
    }

    static final class FakeEntityEdgeOperations extends ThrowingRecordOperations<EntityEdge>
            implements EntityEdgeOperations {
        final Map<String, float[]> embeddings = new HashMap<>();

        @Override
        public List<EntityEdge> getBetweenNodes(String sourceNodeUuid, String targetNodeUuid) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<EntityEdge> getByNodeUuid(String nodeUuid) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void loadEmbeddings(EntityEdge edge) {
            edge.setFactEmbedding(embeddings.get(edge.getUuid()));
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityEdge> edges) {
            for (EntityEdge edge : edges) {
                loadEmbeddings(edge);
            }
        }
    }

    static final class FakeCommunityNodeOperations extends ThrowingRecordOperations<CommunityNode>
            implements CommunityNodeOperations {
        final Map<String, float[]> embeddings = new HashMap<>();

        @Override
        public void loadNameEmbedding(CommunityNode node) {
            node.setNameEmbedding(embeddings.get(node.getUuid()));
        }
    }

    static final class FakeEpisodeNodeOperations extends ThrowingRecordOperations<EpisodicNode>
            implements EpisodeNodeOperations {
        final Map<String, EpisodicNode> episodes = new HashMap<>();
        final List<List<String>> getByUuidsCalls = new ArrayList<>();

        @Override
        public List<EpisodicNode> getByUuids(List<String> uuids) {
            getByUuidsCalls.add(uuids);
            List<EpisodicNode> found = new ArrayList<>();
            for (String uuid : uuids) {
                if (episodes.containsKey(uuid)) {
                    found.add(episodes.get(uuid));
                }
            }
            return found;
        }

        @Override
        public List<EpisodicNode> getByEntityNodeUuid(String entityNodeUuid) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<EpisodicNode> retrieveEpisodes(OffsetDateTime referenceTime, int lastN, List<String> groupIds,
                EpisodeType source, String saga) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<EpisodicNode> getBySaga(String sagaUuid, OffsetDateTime createdAfter) {
            throw new UnsupportedOperationException();
        }
    }
}
