// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the (community_nodes, community_edges) tuple build_communities returns)
// (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import java.util.List;

/** What {@link Graphiti#buildCommunities} saved. */
public final class BuildCommunitiesResults {
    private final List<CommunityNode> communities;
    private final List<CommunityEdge> communityEdges;

    public BuildCommunitiesResults(List<CommunityNode> communities, List<CommunityEdge> communityEdges) {
        this.communities = Results.list(communities);
        this.communityEdges = Results.list(communityEdges);
    }

    /** The communities, named, summarised and embedded. */
    public List<CommunityNode> getCommunities() {
        return communities;
    }

    /** The membership edges from each community to its entities. */
    public List<CommunityEdge> getCommunityEdges() {
        return communityEdges;
    }
}
