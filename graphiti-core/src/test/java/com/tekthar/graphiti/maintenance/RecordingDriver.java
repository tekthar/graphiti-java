// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/EdgeTestFakes.cs.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.driver.CommunityEdgeOperations;
import com.tekthar.graphiti.driver.CommunityNodeOperations;
import com.tekthar.graphiti.driver.EntityEdgeOperations;
import com.tekthar.graphiti.driver.EntityNodeOperations;
import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.driver.EpisodicEdgeOperations;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.HasEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NextEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.SagaNodeOperations;
import com.tekthar.graphiti.driver.SearchOperations;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.GenerateOptions;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.LLMClientResponse;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The in-memory driver with recorded edge searches. {@code edgeSearchOverride}, when set, answers every edge full-text
 * and similarity search instead of the store (return {@code null} to fall through).
 */
final class RecordingDriver implements GraphDriver {
    final InMemoryGraphDriver inner = new InMemoryGraphDriver();
    final List<EdgeSearchCall> edgeSearches = Collections.synchronizedList(new ArrayList<>());
    volatile Function<SearchFilters, List<EntityEdge>> edgeSearchOverride;
    private final SearchOperations search = new RecordingSearchOperations(inner.searchOps());

    /** The filters of the full-text edge searches: one per search call. */
    List<SearchFilters> searchFiltersUsed() {
        List<SearchFilters> result = new ArrayList<>();
        synchronized (edgeSearches) {
            for (EdgeSearchCall s : edgeSearches) {
                if (s.kind.equals("fulltext")) {
                    result.add(s.filter);
                }
            }
        }
        return result;
    }

    @Override
    public String getProvider() {
        return inner.getProvider();
    }

    @Override
    public EpisodeNodeOperations episodeNodeOps() {
        return inner.episodeNodeOps();
    }

    @Override
    public EntityNodeOperations entityNodeOps() {
        return inner.entityNodeOps();
    }

    @Override
    public CommunityNodeOperations communityNodeOps() {
        return inner.communityNodeOps();
    }

    @Override
    public SagaNodeOperations sagaNodeOps() {
        return inner.sagaNodeOps();
    }

    @Override
    public EpisodicEdgeOperations episodicEdgeOps() {
        return inner.episodicEdgeOps();
    }

    @Override
    public EntityEdgeOperations entityEdgeOps() {
        return inner.entityEdgeOps();
    }

    @Override
    public CommunityEdgeOperations communityEdgeOps() {
        return inner.communityEdgeOps();
    }

    @Override
    public HasEpisodeEdgeOperations hasEpisodeEdgeOps() {
        return inner.hasEpisodeEdgeOps();
    }

    @Override
    public NextEpisodeEdgeOperations nextEpisodeEdgeOps() {
        return inner.nextEpisodeEdgeOps();
    }

    @Override
    public SearchOperations searchOps() {
        return search;
    }

    @Override
    public GraphMaintenanceOperations graphOps() {
        return inner.graphOps();
    }

    @Override
    public void addNodesAndEdgesBulk(List<EpisodicNode> episodicNodes, List<EpisodicEdge> episodicEdges,
            List<EntityNode> entityNodes, List<EntityEdge> entityEdges) {
        inner.addNodesAndEdgesBulk(episodicNodes, episodicEdges, entityNodes, entityEdges);
    }

    private final class RecordingSearchOperations implements SearchOperations {
        private final SearchOperations ops;

        RecordingSearchOperations(SearchOperations ops) {
            this.ops = ops;
        }

        @Override
        public List<EntityNode> nodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
                int limit) {
            return ops.nodeFulltextSearch(query, searchFilter, groupIds, limit);
        }

        @Override
        public List<EntityNode> nodeSimilaritySearch(float[] searchVector, SearchFilters searchFilter,
                List<String> groupIds, int limit, double minScore) {
            return ops.nodeSimilaritySearch(searchVector, searchFilter, groupIds, limit, minScore);
        }

        @Override
        public List<EntityNode> nodeBfsSearch(List<String> originUuids, SearchFilters searchFilter, int maxDepth,
                List<String> groupIds, int limit) {
            return ops.nodeBfsSearch(originUuids, searchFilter, maxDepth, groupIds, limit);
        }

        @Override
        public List<EntityEdge> edgeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
                int limit) {
            edgeSearches.add(new EdgeSearchCall("fulltext", searchFilter, null));
            Function<SearchFilters, List<EntityEdge>> override = edgeSearchOverride;
            List<EntityEdge> edges = override == null ? null : override.apply(searchFilter);
            return edges != null ? edges : ops.edgeFulltextSearch(query, searchFilter, groupIds, limit);
        }

        @Override
        public List<EntityEdge> edgeSimilaritySearch(float[] searchVector, String sourceNodeUuid,
                String targetNodeUuid, SearchFilters searchFilter, List<String> groupIds, int limit,
                double minScore) {
            edgeSearches.add(new EdgeSearchCall("similarity", searchFilter, searchVector));
            Function<SearchFilters, List<EntityEdge>> override = edgeSearchOverride;
            List<EntityEdge> edges = override == null ? null : override.apply(searchFilter);
            return edges != null ? edges : ops.edgeSimilaritySearch(searchVector, sourceNodeUuid, targetNodeUuid,
                    searchFilter, groupIds, limit, minScore);
        }

        @Override
        public List<EntityEdge> edgeBfsSearch(List<String> originUuids, int maxDepth, SearchFilters searchFilter,
                List<String> groupIds, int limit) {
            edgeSearches.add(new EdgeSearchCall("bfs", searchFilter, null));
            return ops.edgeBfsSearch(originUuids, maxDepth, searchFilter, groupIds, limit);
        }

        @Override
        public List<EpisodicNode> episodeFulltextSearch(String query, SearchFilters searchFilter,
                List<String> groupIds, int limit) {
            return ops.episodeFulltextSearch(query, searchFilter, groupIds, limit);
        }

        @Override
        public List<CommunityNode> communityFulltextSearch(String query, List<String> groupIds, int limit) {
            return ops.communityFulltextSearch(query, groupIds, limit);
        }

        @Override
        public List<CommunityNode> communitySimilaritySearch(float[] searchVector, List<String> groupIds, int limit,
                double minScore) {
            return ops.communitySimilaritySearch(searchVector, groupIds, limit, minScore);
        }

        @Override
        public Set<String> getConnectedNodeUuids(String centerNodeUuid, List<String> candidateUuids) {
            return ops.getConnectedNodeUuids(centerNodeUuid, candidateUuids);
        }
    }
}
