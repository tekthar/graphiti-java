// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_config.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Search results per scope, each list best first, with the reranker's scores. Immutable; the lists are unmodifiable
 * (the records in them are the driver's mutable model objects).
 *
 * <p>As upstream, the score lists are cut to the same limit as the results but are not guaranteed to line up with them
 * one to one for every reranker (for example, the node-distance edge reranker scores source nodes).
 */
public final class SearchResults {
    private static final SearchResults EMPTY = new Builder().build();

    private final List<EntityEdge> edges;
    private final List<Double> edgeRerankerScores;
    private final List<EntityNode> nodes;
    private final List<Double> nodeRerankerScores;
    private final Map<String, List<String>> nodeEpisodeUuids;
    private final List<EpisodicNode> episodes;
    private final List<Double> episodeRerankerScores;
    private final List<CommunityNode> communities;
    private final List<Double> communityRerankerScores;

    private SearchResults(Builder b) {
        this.edges = copy(b.edges);
        this.edgeRerankerScores = copy(b.edgeRerankerScores);
        this.nodes = copy(b.nodes);
        this.nodeRerankerScores = copy(b.nodeRerankerScores);
        this.nodeEpisodeUuids = copyMap(b.nodeEpisodeUuids);
        this.episodes = copy(b.episodes);
        this.episodeRerankerScores = copy(b.episodeRerankerScores);
        this.communities = copy(b.communities);
        this.communityRerankerScores = copy(b.communityRerankerScores);
    }

    /** Results with nothing in them. */
    public static SearchResults empty() {
        return EMPTY;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A builder pre-filled with these results. */
    public Builder toBuilder() {
        return new Builder().edges(edges).edgeRerankerScores(edgeRerankerScores).nodes(nodes)
                .nodeRerankerScores(nodeRerankerScores).nodeEpisodeUuids(nodeEpisodeUuids).episodes(episodes)
                .episodeRerankerScores(episodeRerankerScores).communities(communities)
                .communityRerankerScores(communityRerankerScores);
    }

    /** Facts found. */
    public List<EntityEdge> getEdges() {
        return edges;
    }

    /** Reranker scores for {@link #getEdges()}. */
    public List<Double> getEdgeRerankerScores() {
        return edgeRerankerScores;
    }

    /** Entities found. */
    public List<EntityNode> getNodes() {
        return nodes;
    }

    /** Reranker scores for {@link #getNodes()}. */
    public List<Double> getNodeRerankerScores() {
        return nodeRerankerScores;
    }

    /**
     * For each entity in {@link #getNodes()}, the ids of the readable episodes that mention it. Filled only when the
     * search ran with an {@link EpisodeAccessFilter} (graphiti-net extension); otherwise {@code null}, and
     * {@link SearchUtils#getMentioningEpisodeUuids} fetches them. Facts carry theirs in
     * {@link EntityEdge#getEpisodes()}.
     */
    public Map<String, List<String>> getNodeEpisodeUuids() {
        return nodeEpisodeUuids;
    }

    /** Episodes found. */
    public List<EpisodicNode> getEpisodes() {
        return episodes;
    }

    /** Reranker scores for {@link #getEpisodes()}. */
    public List<Double> getEpisodeRerankerScores() {
        return episodeRerankerScores;
    }

    /** Communities found. */
    public List<CommunityNode> getCommunities() {
        return communities;
    }

    /** Reranker scores for {@link #getCommunities()}. */
    public List<Double> getCommunityRerankerScores() {
        return communityRerankerScores;
    }

    /**
     * Concatenates several results, scope by scope, in order. No deduplication, as upstream.
     *
     * @param resultsList the results to merge
     * @return one result holding everything; empty if the list is empty
     */
    public static SearchResults merge(Iterable<SearchResults> resultsList) {
        Objects.requireNonNull(resultsList, "resultsList");
        List<EntityEdge> edges = new ArrayList<>();
        List<Double> edgeScores = new ArrayList<>();
        List<EntityNode> nodes = new ArrayList<>();
        List<Double> nodeScores = new ArrayList<>();
        List<EpisodicNode> episodes = new ArrayList<>();
        List<Double> episodeScores = new ArrayList<>();
        List<CommunityNode> communities = new ArrayList<>();
        List<Double> communityScores = new ArrayList<>();
        Map<String, List<String>> nodeEpisodeUuids = null;

        for (SearchResults result : resultsList) {
            if (result.nodeEpisodeUuids != null) {
                if (nodeEpisodeUuids == null) {
                    nodeEpisodeUuids = new LinkedHashMap<>();
                }
                nodeEpisodeUuids.putAll(result.nodeEpisodeUuids);
            }
            edges.addAll(result.edges);
            edgeScores.addAll(result.edgeRerankerScores);
            nodes.addAll(result.nodes);
            nodeScores.addAll(result.nodeRerankerScores);
            episodes.addAll(result.episodes);
            episodeScores.addAll(result.episodeRerankerScores);
            communities.addAll(result.communities);
            communityScores.addAll(result.communityRerankerScores);
        }

        return new Builder().edges(edges).edgeRerankerScores(edgeScores).nodes(nodes).nodeRerankerScores(nodeScores)
                .nodeEpisodeUuids(nodeEpisodeUuids).episodes(episodes).episodeRerankerScores(episodeScores)
                .communities(communities).communityRerankerScores(communityScores).build();
    }

    private static <T> List<T> copy(List<T> list) {
        return list == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(list));
    }

    private static Map<String, List<String>> copyMap(Map<String, List<String>> map) {
        if (map == null) {
            return null;
        }
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : map.entrySet()) {
            result.put(entry.getKey(), Collections.unmodifiableList(new ArrayList<>(entry.getValue())));
        }
        return Collections.unmodifiableMap(result);
    }

    @Override
    public String toString() {
        return "SearchResults{edges=" + edges.size() + ", nodes=" + nodes.size() + ", episodes=" + episodes.size()
                + ", communities=" + communities.size() + "}";
    }

    /** Builds {@link SearchResults}. Unset lists are empty. */
    public static final class Builder {
        private List<EntityEdge> edges;
        private List<Double> edgeRerankerScores;
        private List<EntityNode> nodes;
        private List<Double> nodeRerankerScores;
        private Map<String, List<String>> nodeEpisodeUuids;
        private List<EpisodicNode> episodes;
        private List<Double> episodeRerankerScores;
        private List<CommunityNode> communities;
        private List<Double> communityRerankerScores;

        public Builder edges(List<EntityEdge> value) {
            this.edges = value;
            return this;
        }

        public Builder edgeRerankerScores(List<Double> value) {
            this.edgeRerankerScores = value;
            return this;
        }

        public Builder nodes(List<EntityNode> value) {
            this.nodes = value;
            return this;
        }

        public Builder nodeRerankerScores(List<Double> value) {
            this.nodeRerankerScores = value;
            return this;
        }

        public Builder nodeEpisodeUuids(Map<String, List<String>> value) {
            this.nodeEpisodeUuids = value;
            return this;
        }

        public Builder episodes(List<EpisodicNode> value) {
            this.episodes = value;
            return this;
        }

        public Builder episodeRerankerScores(List<Double> value) {
            this.episodeRerankerScores = value;
            return this;
        }

        public Builder communities(List<CommunityNode> value) {
            this.communities = value;
            return this;
        }

        public Builder communityRerankerScores(List<Double> value) {
            this.communityRerankerScores = value;
            return this;
        }

        public SearchResults build() {
            return new SearchResults(this);
        }
    }
}
