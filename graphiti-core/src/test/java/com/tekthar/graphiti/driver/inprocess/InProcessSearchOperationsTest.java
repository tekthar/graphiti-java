// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: the in-process search over records a driver has loaded (GraphRecords), as a driver whose
// backend cannot search (Atlassian Active Objects) would use it.

package com.tekthar.graphiti.driver.inprocess;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class InProcessSearchOperationsTest {
    private static final OffsetDateTime CREATED = OffsetDateTime.of(2025, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private static EntityNode entity(String group, String name, float[] embedding) {
        EntityNode n = new EntityNode(name, group);
        n.setCreatedAt(CREATED);
        n.setNameEmbedding(embedding);
        return n;
    }

    @Test
    void searchesLoadedRecordsAndReturnsCopiesWithoutEmbeddings() {
        EntityNode alice = entity("g", "Alice quokka", new float[] {1, 0, 0});
        EntityNode bob = entity("g", "Bob", new float[] {0, 1, 0});
        EntityNode other = entity("h", "Other quokka", new float[] {1, 0, 0});
        EntityEdge knows = new EntityEdge("g", alice.getUuid(), bob.getUuid(), CREATED, "KNOWS", "Alice knows Bob");
        knows.setFactEmbedding(new float[] {0, 0, 1});
        EpisodicNode episode = new EpisodicNode("e", "g", EpisodeType.TEXT, "test", "Alice met Bob", CREATED);
        EpisodicEdge mention = new EpisodicEdge("g", episode.getUuid(), alice.getUuid(), CREATED);
        GraphRecords records = new GraphRecords(List.of(alice, bob, other), List.of(knows), List.of(episode),
                List.of(mention), null, null);

        List<List<String>> hints = new ArrayList<>();
        InProcessSearchOperations ops = new InProcessSearchOperations(new GraphSource() {
            @Override
            public <T> T read(List<String> groupIds, java.util.function.Function<InProcessGraph, T> reader) {
                hints.add(groupIds);
                return reader.apply(records);
            }
        });

        List<EntityNode> keyword = ops.nodeFulltextSearch("quokka", SearchFilters.NONE, List.of("g"), 10);
        assertEquals(List.of(alice.getUuid()), keyword.stream().map(EntityNode::getUuid).collect(Collectors.toList()));
        assertNotSame(alice, keyword.get(0));
        assertNull(keyword.get(0).getNameEmbedding());
        assertNotNull(alice.getNameEmbedding());
        assertTrue(keyword.get(0).getLabels().contains(FilterEvaluator.ENTITY_LABEL));

        List<EntityNode> similar = ops.nodeSimilaritySearch(new float[] {1, 0, 0}, SearchFilters.NONE, null, 10, 0.6);
        assertEquals(Set.of(alice.getUuid(), other.getUuid()),
                similar.stream().map(EntityNode::getUuid).collect(Collectors.toSet()));

        List<EntityEdge> facts = ops.edgeBfsSearch(List.of(episode.getUuid()), 2, SearchFilters.NONE, List.of("g"),
                10);
        assertEquals(1, facts.size());
        assertNull(facts.get(0).getFactEmbedding());
        assertEquals(Set.of(bob.getUuid()), ops.getConnectedNodeUuids(alice.getUuid(), List.of(bob.getUuid())));

        // Keyword and vector searches pass their groups as a hint; traversals pass none.
        assertEquals(List.of("g"), hints.get(0));
        assertNull(hints.get(1));
        assertNull(hints.get(2));
    }

    @Test
    void vectorMathFollowsNeo4jSimilarity() {
        assertEquals(1.0, VectorMath.similarity(new float[] {1, 0}, new float[] {2, 0}), 1e-9);
        assertEquals(0.5, VectorMath.similarity(new float[] {1, 0}, new float[] {0, 1}), 1e-9);
        assertEquals(0.0, VectorMath.similarity(new float[] {1, 0}, new float[] {-1, 0}), 1e-9);
        assertNull(VectorMath.similarity(new float[] {1, 0}, new float[] {0, 0}));
        assertNull(VectorMath.similarity(new float[] {1, 0}, new float[] {1, 0, 0}));
    }

    @Test
    void jsonValuesCompareNumbersByValue() {
        assertTrue(JsonValues.jsonEquals(1L, 1.0));
        assertTrue(JsonValues.jsonEquals(1, 1L));
        assertTrue(JsonValues.jsonEquals("a", "a"));
        assertTrue(!JsonValues.jsonEquals("1", 1L));
        assertTrue(JsonValues.jsonEquals(List.of(1L, "x"), List.of(1, "x")));
        assertTrue(JsonValues.jsonEquals(null, null));
        assertTrue(!JsonValues.jsonEquals(true, "true"));
    }
}
