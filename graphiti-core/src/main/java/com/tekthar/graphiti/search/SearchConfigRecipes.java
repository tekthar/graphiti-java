// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config_recipes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/**
 * Ready-made search configurations, as upstream's {@code search_config_recipes.py}.
 *
 * <p>The configs are immutable, so changing a recipe
 * ({@code SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF.toBuilder().limit(5).build()}) never affects other callers.
 * Upstream mutates the shared module-level recipe in {@code Graphiti.search} ({@code search_config.limit =
 * num_results}); that leak is not reproduced.
 */
public final class SearchConfigRecipes {
    /**
     * Hybrid search with RRF reranking over facts, entities, episodes and communities
     * ({@code COMBINED_HYBRID_SEARCH_RRF}).
     */
    public static final SearchConfig COMBINED_HYBRID_SEARCH_RRF = SearchConfig.builder()
            .edgeConfig(EdgeSearchConfig.builder()
                    .searchMethods(EdgeSearchMethod.BM25, EdgeSearchMethod.COSINE_SIMILARITY)
                    .reranker(EdgeReranker.RRF).build())
            .nodeConfig(NodeSearchConfig.builder()
                    .searchMethods(NodeSearchMethod.BM25, NodeSearchMethod.COSINE_SIMILARITY)
                    .reranker(NodeReranker.RRF).build())
            .episodeConfig(EpisodeSearchConfig.builder()
                    .searchMethods(EpisodeSearchMethod.BM25)
                    .reranker(EpisodeReranker.RRF).build())
            .communityConfig(CommunitySearchConfig.builder()
                    .searchMethods(CommunitySearchMethod.BM25, CommunitySearchMethod.COSINE_SIMILARITY)
                    .reranker(CommunityReranker.RRF).build())
            .build();

    /**
     * Hybrid search with MMR reranking (lambda 1) over facts, entities and communities, and RRF over episodes
     * ({@code COMBINED_HYBRID_SEARCH_MMR}).
     */
    public static final SearchConfig COMBINED_HYBRID_SEARCH_MMR = SearchConfig.builder()
            .edgeConfig(EdgeSearchConfig.builder()
                    .searchMethods(EdgeSearchMethod.BM25, EdgeSearchMethod.COSINE_SIMILARITY)
                    .reranker(EdgeReranker.MMR).mmrLambda(1).build())
            .nodeConfig(NodeSearchConfig.builder()
                    .searchMethods(NodeSearchMethod.BM25, NodeSearchMethod.COSINE_SIMILARITY)
                    .reranker(NodeReranker.MMR).mmrLambda(1).build())
            .episodeConfig(EpisodeSearchConfig.builder()
                    .searchMethods(EpisodeSearchMethod.BM25)
                    .reranker(EpisodeReranker.RRF).build())
            .communityConfig(CommunitySearchConfig.builder()
                    .searchMethods(CommunitySearchMethod.BM25, CommunitySearchMethod.COSINE_SIMILARITY)
                    .reranker(CommunityReranker.MMR).mmrLambda(1).build())
            .build();

    /**
     * Full-text, similarity and breadth-first search with cross-encoder reranking over every scope
     * ({@code COMBINED_HYBRID_SEARCH_CROSS_ENCODER}).
     */
    public static final SearchConfig COMBINED_HYBRID_SEARCH_CROSS_ENCODER = SearchConfig.builder()
            .edgeConfig(EdgeSearchConfig.builder()
                    .searchMethods(EdgeSearchMethod.BM25, EdgeSearchMethod.COSINE_SIMILARITY, EdgeSearchMethod.BFS)
                    .reranker(EdgeReranker.CROSS_ENCODER).build())
            .nodeConfig(NodeSearchConfig.builder()
                    .searchMethods(NodeSearchMethod.BM25, NodeSearchMethod.COSINE_SIMILARITY, NodeSearchMethod.BFS)
                    .reranker(NodeReranker.CROSS_ENCODER).build())
            .episodeConfig(EpisodeSearchConfig.builder()
                    .searchMethods(EpisodeSearchMethod.BM25)
                    .reranker(EpisodeReranker.CROSS_ENCODER).build())
            .communityConfig(CommunitySearchConfig.builder()
                    .searchMethods(CommunitySearchMethod.BM25, CommunitySearchMethod.COSINE_SIMILARITY)
                    .reranker(CommunityReranker.CROSS_ENCODER).build())
            .build();

    /** Hybrid fact search with RRF reranking ({@code EDGE_HYBRID_SEARCH_RRF}). */
    public static final SearchConfig EDGE_HYBRID_SEARCH_RRF = edgeHybrid(EdgeReranker.RRF);

    /** Hybrid fact search with MMR reranking ({@code EDGE_HYBRID_SEARCH_MMR}). */
    public static final SearchConfig EDGE_HYBRID_SEARCH_MMR = edgeHybrid(EdgeReranker.MMR);

    /**
     * Hybrid fact search with node-distance reranking; needs a centre node ({@code EDGE_HYBRID_SEARCH_NODE_DISTANCE}).
     */
    public static final SearchConfig EDGE_HYBRID_SEARCH_NODE_DISTANCE = edgeHybrid(EdgeReranker.NODE_DISTANCE);

    /** Hybrid fact search with episode-mentions reranking ({@code EDGE_HYBRID_SEARCH_EPISODE_MENTIONS}). */
    public static final SearchConfig EDGE_HYBRID_SEARCH_EPISODE_MENTIONS = edgeHybrid(EdgeReranker.EPISODE_MENTIONS);

    /**
     * Full-text, similarity and breadth-first fact search with cross-encoder reranking
     * ({@code EDGE_HYBRID_SEARCH_CROSS_ENCODER}).
     */
    public static final SearchConfig EDGE_HYBRID_SEARCH_CROSS_ENCODER = SearchConfig.builder()
            .edgeConfig(EdgeSearchConfig.builder()
                    .searchMethods(EdgeSearchMethod.BM25, EdgeSearchMethod.COSINE_SIMILARITY, EdgeSearchMethod.BFS)
                    .reranker(EdgeReranker.CROSS_ENCODER).build())
            .limit(10)
            .build();

    /** Hybrid entity search with RRF reranking ({@code NODE_HYBRID_SEARCH_RRF}). */
    public static final SearchConfig NODE_HYBRID_SEARCH_RRF = nodeHybrid(NodeReranker.RRF);

    /** Hybrid entity search with MMR reranking ({@code NODE_HYBRID_SEARCH_MMR}). */
    public static final SearchConfig NODE_HYBRID_SEARCH_MMR = nodeHybrid(NodeReranker.MMR);

    /**
     * Hybrid entity search with node-distance reranking; needs a centre node
     * ({@code NODE_HYBRID_SEARCH_NODE_DISTANCE}).
     */
    public static final SearchConfig NODE_HYBRID_SEARCH_NODE_DISTANCE = nodeHybrid(NodeReranker.NODE_DISTANCE);

    /** Hybrid entity search with episode-mentions reranking ({@code NODE_HYBRID_SEARCH_EPISODE_MENTIONS}). */
    public static final SearchConfig NODE_HYBRID_SEARCH_EPISODE_MENTIONS = nodeHybrid(NodeReranker.EPISODE_MENTIONS);

    /**
     * Full-text, similarity and breadth-first entity search with cross-encoder reranking
     * ({@code NODE_HYBRID_SEARCH_CROSS_ENCODER}).
     */
    public static final SearchConfig NODE_HYBRID_SEARCH_CROSS_ENCODER = SearchConfig.builder()
            .nodeConfig(NodeSearchConfig.builder()
                    .searchMethods(NodeSearchMethod.BM25, NodeSearchMethod.COSINE_SIMILARITY, NodeSearchMethod.BFS)
                    .reranker(NodeReranker.CROSS_ENCODER).build())
            .limit(10)
            .build();

    /** Hybrid community search with RRF reranking ({@code COMMUNITY_HYBRID_SEARCH_RRF}). */
    public static final SearchConfig COMMUNITY_HYBRID_SEARCH_RRF = communityHybrid(CommunityReranker.RRF);

    /** Hybrid community search with MMR reranking ({@code COMMUNITY_HYBRID_SEARCH_MMR}). */
    public static final SearchConfig COMMUNITY_HYBRID_SEARCH_MMR = communityHybrid(CommunityReranker.MMR);

    /**
     * Hybrid community search with cross-encoder reranking, limit 3 ({@code COMMUNITY_HYBRID_SEARCH_CROSS_ENCODER}).
     */
    public static final SearchConfig COMMUNITY_HYBRID_SEARCH_CROSS_ENCODER =
            communityHybrid(CommunityReranker.CROSS_ENCODER).toBuilder().limit(3).build();

    private SearchConfigRecipes() {
    }

    private static SearchConfig edgeHybrid(EdgeReranker reranker) {
        return SearchConfig.builder()
                .edgeConfig(EdgeSearchConfig.builder()
                        .searchMethods(EdgeSearchMethod.BM25, EdgeSearchMethod.COSINE_SIMILARITY)
                        .reranker(reranker).build())
                .build();
    }

    private static SearchConfig nodeHybrid(NodeReranker reranker) {
        return SearchConfig.builder()
                .nodeConfig(NodeSearchConfig.builder()
                        .searchMethods(NodeSearchMethod.BM25, NodeSearchMethod.COSINE_SIMILARITY)
                        .reranker(reranker).build())
                .build();
    }

    private static SearchConfig communityHybrid(CommunityReranker reranker) {
        return SearchConfig.builder()
                .communityConfig(CommunitySearchConfig.builder()
                        .searchMethods(CommunitySearchMethod.BM25, CommunitySearchMethod.COSINE_SIMILARITY)
                        .reranker(reranker).build())
                .build();
    }
}
