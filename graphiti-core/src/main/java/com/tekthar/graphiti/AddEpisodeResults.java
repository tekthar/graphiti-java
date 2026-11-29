// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (AddEpisodeResults) (Graphiti v0.31.2), by way of graphiti-net.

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
import java.util.Objects;

/** What {@link Graphiti#addEpisode} added or changed (upstream {@code AddEpisodeResults}). */
public final class AddEpisodeResults {
    private final EpisodicNode episode;
    private final List<EpisodicEdge> episodicEdges;
    private final List<EntityNode> nodes;
    private final List<EntityEdge> edges;
    private final List<CommunityNode> communities;
    private final List<CommunityEdge> communityEdges;
    private final TokenUsage tokenUsage;
    private final Map<String, PromptTokenUsage> tokenUsageByPrompt;

    public AddEpisodeResults(EpisodicNode episode, List<EpisodicEdge> episodicEdges, List<EntityNode> nodes,
            List<EntityEdge> edges, List<CommunityNode> communities, List<CommunityEdge> communityEdges,
            TokenUsage tokenUsage, Map<String, PromptTokenUsage> tokenUsageByPrompt) {
        this.episode = Objects.requireNonNull(episode, "episode");
        this.episodicEdges = Results.list(episodicEdges);
        this.nodes = Results.list(nodes);
        this.edges = Results.list(edges);
        this.communities = Results.list(communities);
        this.communityEdges = Results.list(communityEdges);
        this.tokenUsage = tokenUsage == null ? new TokenUsage(0, 0) : tokenUsage;
        this.tokenUsageByPrompt = tokenUsageByPrompt == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(tokenUsageByPrompt);
    }

    /** The episode. */
    public EpisodicNode getEpisode() {
        return episode;
    }

    /** The links from the episode to the entities it mentions. */
    public List<EpisodicEdge> getEpisodicEdges() {
        return episodicEdges;
    }

    /** The entities the episode mentions, resolved against the graph and with updated summaries. */
    public List<EntityNode> getNodes() {
        return nodes;
    }

    /** The facts the episode states, followed by the existing facts it invalidated. */
    public List<EntityEdge> getEdges() {
        return edges;
    }

    /** Communities updated, when {@code updateCommunities} was set. */
    public List<CommunityNode> getCommunities() {
        return communities;
    }

    /** Community memberships added, when {@code updateCommunities} was set. */
    public List<CommunityEdge> getCommunityEdges() {
        return communityEdges;
    }

    /**
     * Tokens the LLM calls of this call used, in total. Measured for this call only, even when other calls run
     * concurrently. A graphiti-net addition.
     */
    public TokenUsage getTokenUsage() {
        return tokenUsage;
    }

    /** Tokens per prompt name for this call. A graphiti-net addition. */
    public Map<String, PromptTokenUsage> getTokenUsageByPrompt() {
        return tokenUsageByPrompt;
    }
}
