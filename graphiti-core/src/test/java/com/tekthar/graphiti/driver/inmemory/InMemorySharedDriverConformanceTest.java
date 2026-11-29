// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/InMemory/InMemoryDriverConformanceTests.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.inmemory;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.conformance.DriverConformanceSuite;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The conformance suite against one in-memory driver shared by every test and pre-filled with look-alike records in
 * another group, as a shared database would be. This checks the suite itself copes with a shared store.
 */
class InMemorySharedDriverConformanceTest extends DriverConformanceSuite {
    private static final GraphDriver SHARED = createShared();

    @Override
    protected boolean isIsolated() {
        return false;
    }

    @Override
    protected int embeddingDimension() {
        return 4;
    }

    @Override
    protected GraphDriver createDriver() {
        return SHARED;
    }

    @Override
    protected void closeDriver(GraphDriver driver) {
        // Shared by every test.
    }

    private static GraphDriver createShared() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        String noise = "noise";
        OffsetDateTime created = OffsetDateTime.of(2025, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        float[][] vectors = {{1, 0, 0, 0}, {0, 1, 0, 0}, {0, 0, 1, 0}, {0.8f, 0.6f, 0, 0}};

        List<EntityNode> entities = new ArrayList<>();
        for (int i = 0; i < vectors.length; i++) {
            EntityNode n = new EntityNode("keyword quokka zebra Alice " + i, noise);
            n.setSummary("keyword marsupial crossing zanzibar");
            n.setLabels(List.of("Person", "Place", "Employee"));
            n.setNameEmbedding(vectors[i]);
            n.setCreatedAt(created);
            Map<String, Object> attributes = new LinkedHashMap<>();
            attributes.put("age", 30L);
            attributes.put("weight", 5L);
            attributes.put("colour", "red");
            n.setAttributes(attributes);
            entities.add(n);
        }
        driver.entityNodeOps().saveBulk(entities);

        List<EntityEdge> facts = new ArrayList<>();
        for (int i = 0; i < vectors.length; i++) {
            EntityEdge e = new EntityEdge(noise, entities.get(i).getUuid(),
                    entities.get((i + 1) % entities.size()).getUuid(), created, "LIKES",
                    "keyword mentors pottery chess");
            e.setFactEmbedding(vectors[i]);
            e.setValidAt(created);
            facts.add(e);
        }
        driver.entityEdgeOps().saveBulk(facts);

        List<EpisodicNode> episodes = new ArrayList<>();
        for (int i = 0; i < vectors.length; i++) {
            EpisodicNode e = new EpisodicNode("noise " + i, noise, EpisodeType.TEXT, "lighthouse",
                    "keyword lighthouse budget", created.plusDays(i));
            e.setCreatedAt(created);
            episodes.add(e);
        }
        driver.episodeNodeOps().saveBulk(episodes);

        List<CommunityNode> communities = new ArrayList<>();
        for (float[] v : vectors) {
            CommunityNode c = new CommunityNode("Glacier Hikers keyword", noise);
            c.setNameEmbedding(v);
            c.setCreatedAt(created);
            communities.add(c);
        }
        driver.communityNodeOps().saveBulk(communities);
        return driver;
    }
}
