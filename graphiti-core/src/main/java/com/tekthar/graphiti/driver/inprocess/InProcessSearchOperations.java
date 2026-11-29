// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemorySearchOperations.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.inprocess;

import com.tekthar.graphiti.driver.SearchOperations;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * {@link SearchOperations} run in process by {@link InProcessSearch} over the records a {@link GraphSource} gives:
 * BM25 full-text, exact cosine similarity and breadth-first traversal. Results are copies without embeddings
 * ({@link RecordCopies}), made while the source's view is held.
 *
 * <p>The in-memory driver's search operations are this class over its store. A driver whose backend has no vector or
 * full-text search can use it as its {@code searchOps()} by supplying a source that loads records.
 */
public class InProcessSearchOperations implements SearchOperations {
    private final GraphSource source;

    public InProcessSearchOperations(GraphSource source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    @Override
    public List<EntityNode> nodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        Objects.requireNonNull(searchFilter, "searchFilter");
        return source.read(groupIds, g -> copyEntities(
                new InProcessSearch(g).nodeFulltextSearch(query, searchFilter, groupIds, limit)));
    }

    @Override
    public List<EntityNode> nodeSimilaritySearch(float[] searchVector, SearchFilters searchFilter,
            List<String> groupIds, int limit, double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        Objects.requireNonNull(searchFilter, "searchFilter");
        return source.read(groupIds, g -> copyEntities(
                new InProcessSearch(g).nodeSimilaritySearch(searchVector, searchFilter, groupIds, limit, minScore)));
    }

    @Override
    public List<EntityNode> nodeBfsSearch(List<String> originUuids, SearchFilters searchFilter, int maxDepth,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(originUuids, "originUuids");
        Objects.requireNonNull(searchFilter, "searchFilter");
        return source.read(null, g -> copyEntities(
                new InProcessSearch(g).nodeBfsSearch(originUuids, searchFilter, maxDepth, groupIds, limit)));
    }

    @Override
    public List<EntityEdge> edgeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        Objects.requireNonNull(searchFilter, "searchFilter");
        return source.read(groupIds, g -> copyEdges(
                new InProcessSearch(g).edgeFulltextSearch(query, searchFilter, groupIds, limit)));
    }

    @Override
    public List<EntityEdge> edgeSimilaritySearch(float[] searchVector, String sourceNodeUuid, String targetNodeUuid,
            SearchFilters searchFilter, List<String> groupIds, int limit, double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        Objects.requireNonNull(searchFilter, "searchFilter");
        return source.read(groupIds, g -> copyEdges(new InProcessSearch(g).edgeSimilaritySearch(
                searchVector, sourceNodeUuid, targetNodeUuid, searchFilter, groupIds, limit, minScore)));
    }

    @Override
    public List<EntityEdge> edgeBfsSearch(List<String> originUuids, int maxDepth, SearchFilters searchFilter,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(originUuids, "originUuids");
        Objects.requireNonNull(searchFilter, "searchFilter");
        return source.read(null, g -> copyEdges(
                new InProcessSearch(g).edgeBfsSearch(originUuids, maxDepth, searchFilter, groupIds, limit)));
    }

    @Override
    public List<EpisodicNode> episodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        return source.read(groupIds, g -> {
            List<EpisodicNode> result = new ArrayList<>();
            for (EpisodicNode e : new InProcessSearch(g).episodeFulltextSearch(query, searchFilter, groupIds, limit)) {
                result.add(RecordCopies.copy(e));
            }
            return result;
        });
    }

    @Override
    public List<CommunityNode> communityFulltextSearch(String query, List<String> groupIds, int limit) {
        return source.read(groupIds, g -> copyCommunities(
                new InProcessSearch(g).communityFulltextSearch(query, groupIds, limit)));
    }

    @Override
    public List<CommunityNode> communitySimilaritySearch(float[] searchVector, List<String> groupIds, int limit,
            double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        return source.read(groupIds, g -> copyCommunities(
                new InProcessSearch(g).communitySimilaritySearch(searchVector, groupIds, limit, minScore)));
    }

    @Override
    public Set<String> getConnectedNodeUuids(String centerNodeUuid, List<String> candidateUuids) {
        Objects.requireNonNull(candidateUuids, "candidateUuids");
        return source.read(null, g -> new InProcessSearch(g).getConnectedNodeUuids(centerNodeUuid, candidateUuids));
    }

    private static List<EntityNode> copyEntities(List<EntityNode> nodes) {
        List<EntityNode> result = new ArrayList<>(nodes.size());
        for (EntityNode n : nodes) {
            result.add(RecordCopies.copy(n, false));
        }
        return result;
    }

    private static List<EntityEdge> copyEdges(List<EntityEdge> edges) {
        List<EntityEdge> result = new ArrayList<>(edges.size());
        for (EntityEdge e : edges) {
            result.add(RecordCopies.copy(e, false));
        }
        return result;
    }

    private static List<CommunityNode> copyCommunities(List<CommunityNode> communities) {
        List<CommunityNode> result = new ArrayList<>(communities.size());
        for (CommunityNode c : communities) {
            result.add(RecordCopies.copy(c, false));
        }
        return result;
    }
}
