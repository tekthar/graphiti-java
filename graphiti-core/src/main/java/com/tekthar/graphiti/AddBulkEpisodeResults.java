// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (AddBulkEpisodeResults) (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.llm.PromptTokenUsage;
import com.tekthar.graphiti.llm.TokenUsage;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** What {@link Graphiti#addEpisodeBulk} added or changed (upstream {@code AddBulkEpisodeResults}). */
public final class AddBulkEpisodeResults {
    private final List<EpisodicNode> episodes;
    private final List<EpisodicEdge> episodicEdges;
    private final List<EntityNode> nodes;
    private final List<EntityEdge> edges;
    private final List<CommunityNode> communities;
    private final List<CommunityEdge> communityEdges;
    private final TokenUsage tokenUsage;
    private final Map<String, PromptTokenUsage> tokenUsageByPrompt;

    public AddBulkEpisodeResults(List<EpisodicNode> episodes, List<EpisodicEdge> episodicEdges,
            List<EntityNode> nodes, List<EntityEdge> edges, List<CommunityNode> communities,
            List<CommunityEdge> communityEdges, TokenUsage tokenUsage, Map<String, PromptTokenUsage> tokenUsageByPrompt) {
        this.episodes = Results.list(episodes);
        this.episodicEdges = Results.list(episodicEdges);
        this.nodes = Results.list(nodes);
        this.edges = Results.list(edges);
        this.communities = Results.list(communities);
        this.communityEdges = Results.list(communityEdges);
        this.tokenUsage = tokenUsage == null ? new TokenUsage(0, 0) : tokenUsage;
        this.tokenUsageByPrompt = tokenUsageByPrompt == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(tokenUsageByPrompt);
    }

    /** The episodes. */
    public List<EpisodicNode> getEpisodes() {
        return episodes;
    }

    /** The links from the episodes to the entities they mention. */
    public List<EpisodicEdge> getEpisodicEdges() {
        return episodicEdges;
    }

    /** The entities the episodes mention. */
    public List<EntityNode> getNodes() {
        return nodes;
    }

    /** The facts the episodes state, followed by the existing facts they invalidated. */
    public List<EntityEdge> getEdges() {
        return edges;
    }

    /** Always empty, as upstream: bulk ingestion does not update communities. */
    public List<CommunityNode> getCommunities() {
        return communities;
    }

    /** Always empty, as upstream. */
    public List<CommunityEdge> getCommunityEdges() {
        return communityEdges;
    }

    /** Tokens the LLM calls of this call used, in total. A graphiti-net addition. */
    public TokenUsage getTokenUsage() {
        return tokenUsage;
    }

    /** Tokens per prompt name for this call. A graphiti-net addition. */
    public Map<String, PromptTokenUsage> getTokenUsageByPrompt() {
        return tokenUsageByPrompt;
    }
}
