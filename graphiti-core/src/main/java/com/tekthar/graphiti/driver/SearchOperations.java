// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import java.util.List;
import java.util.Set;

/**
 * Full-text, vector and graph search. Results come back most relevant first, without embeddings. {@code groupIds}
 * {@code null} means all groups; an empty list matches nothing. Vector searches return only results with cosine similarity at least
 * {@code minScore}. Callers usually pass {@link com.tekthar.graphiti.search.SearchDefaults#RELEVANT_SCHEMA_LIMIT}
 * and {@link com.tekthar.graphiti.search.SearchDefaults#DEFAULT_MIN_SCORE}.
 */
public interface SearchOperations {
    /** Entity keyword search on name and summary. */
    List<EntityNode> nodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds, int limit);

    /** Entity vector search on the name embedding. */
    List<EntityNode> nodeSimilaritySearch(float[] searchVector, SearchFilters searchFilter, List<String> groupIds,
            int limit, double minScore);

    /** Entities reachable from the origin nodes. */
    List<EntityNode> nodeBfsSearch(List<String> originUuids, SearchFilters searchFilter, int maxDepth,
            List<String> groupIds, int limit);

    /** Fact keyword search on name and fact text. */
    List<EntityEdge> edgeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds, int limit);

    /**
     * Fact vector search on the fact embedding, optionally only between two given nodes ({@code null} for either
     * means any).
     */
    List<EntityEdge> edgeSimilaritySearch(float[] searchVector, String sourceNodeUuid, String targetNodeUuid,
            SearchFilters searchFilter, List<String> groupIds, int limit, double minScore);

    /** Facts reachable from the origin nodes. */
    List<EntityEdge> edgeBfsSearch(List<String> originUuids, int maxDepth, SearchFilters searchFilter,
            List<String> groupIds, int limit);

    /** Episode keyword search on content. */
    List<EpisodicNode> episodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit);

    /** Community keyword search on name. */
    List<CommunityNode> communityFulltextSearch(String query, List<String> groupIds, int limit);

    /** Community vector search on the name embedding. */
    List<CommunityNode> communitySimilaritySearch(float[] searchVector, List<String> groupIds, int limit,
            double minScore);

    /**
     * Which of {@code candidateUuids} are joined to {@code centerNodeUuid} by at least one fact, in either
     * direction. Core's node-distance reranker builds on this.
     */
    Set<String> getConnectedNodeUuids(String centerNodeUuid, List<String> candidateUuids);
}
