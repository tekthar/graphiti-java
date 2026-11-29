// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/GraphBuilders.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.Edge;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.Node;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Builders for test records. Embeddings are 4-dimensional. */
final class GraphBuilders {
    static final String GROUP = "group-a";

    static final OffsetDateTime T0 = OffsetDateTime.of(2025, 1, 1, 12, 0, 0, 0, ZoneOffset.UTC);

    private GraphBuilders() {
    }

    static EpisodicNode episode(String content, String group, EpisodeType source, String sourceDescription,
            String uuid) {
        EpisodicNode e = new EpisodicNode("episode", group, source, sourceDescription, content, T0);
        e.setCreatedAt(T0);
        if (uuid != null) {
            e.setUuid(uuid);
        }
        return e;
    }

    static EpisodicNode episode(String content, String group) {
        return episode(content, group, EpisodeType.MESSAGE, "chat", null);
    }

    static EntityNode entity(String name, String group, String summary, float[] embedding, String uuid) {
        EntityNode n = new EntityNode(name, group);
        n.setSummary(summary);
        n.setNameEmbedding(embedding);
        n.setCreatedAt(T0);
        if (uuid != null) {
            n.setUuid(uuid);
        }
        return n;
    }

    static EntityNode entity(String name, String group, String summary) {
        return entity(name, group, summary, null, null);
    }

    static EntityNode entity(String name) {
        return entity(name, GROUP, "", null, null);
    }

    static EntityEdge fact(EntityNode source, EntityNode target, String fact, String name, float[] embedding,
            String group) {
        EntityEdge e = new EntityEdge(group == null ? source.getGroupId() : group, source.getUuid(),
                target.getUuid(), T0, name, fact);
        e.setFactEmbedding(embedding);
        return e;
    }

    static EntityEdge fact(EntityNode source, EntityNode target, String fact, String name) {
        return fact(source, target, fact, name, null, null);
    }

    static EpisodicEdge mention(EpisodicNode episode, EntityNode entity) {
        return new EpisodicEdge(episode.getGroupId(), episode.getUuid(), entity.getUuid(), T0);
    }

    static CommunityNode community(String name, String group) {
        CommunityNode c = new CommunityNode(name, group);
        c.setSummary(name + " summary");
        c.setCreatedAt(T0);
        return c;
    }

    static List<String> nodeIds(List<? extends Node> nodes) {
        List<String> ids = new ArrayList<>();
        for (Node n : nodes) {
            ids.add(n.getUuid());
        }
        return ids;
    }

    static List<String> edgeIds(List<? extends Edge> edges) {
        List<String> ids = new ArrayList<>();
        for (Edge e : edges) {
            ids.add(e.getUuid());
        }
        return ids;
    }
}
