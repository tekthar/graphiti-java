// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/search/test_edge_cross_encoder_rrf_shortlist.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.search.SearchFakes.FakeCrossEncoder;
import com.tekthar.graphiti.search.SearchFakes.Make;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class EdgeCrossEncoderRrfShortlistTest {
    private static final EdgeSearchConfig CONFIG = EdgeSearchConfig.builder()
            .searchMethods(EdgeSearchMethod.BM25, EdgeSearchMethod.COSINE_SIMILARITY)
            .reranker(EdgeReranker.CROSS_ENCODER)
            .build();

    @Test
    void rrfShortlistIncludesCosineTopHit() {
        // RRF + 2*limit shortlist: cosine rank-1 reaches the cross-encoder even when the BM25 list is long.
        int limit = 2;
        List<EntityEdge> bm25Hits = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            bm25Hits.add(Make.edge("bm25-" + i, "bm25-fact-" + i));
        }
        EntityEdge cosineHit = Make.edge("cosine-1", "cosine-top-fact");
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeFulltext = q -> bm25Hits;
        driver.search.edgeSimilarity = v -> Collections.singletonList(cosineHit);
        FakeCrossEncoder crossEncoder = new FakeCrossEncoder(p -> p.equals(cosineHit.getFact()) ? 0.99 : 0.1);

        ScoredResults<EntityEdge> result = SearchEngine.edgeSearch(driver, crossEncoder, "find the cosine top hit",
                new float[] {0.1f, 0.2f, 0.3f}, null, CONFIG, SearchFilters.NONE, limit);

        assertTrue(crossEncoder.rankedPassages.contains(cosineHit.getFact()));
        assertEquals(2 * limit, crossEncoder.rankedPassages.size());
        assertEquals(cosineHit.getUuid(), result.getItems().get(0).getUuid());
        assertEquals(limit, result.getItems().size());
        assertEquals(limit, result.getScores().size());
    }

    @Test
    void smokeAliceWorksAtZepReachesCrossEncoder() {
        // BM25 fills weak hits; cosine has the real answer. RRF shortlists up to 2 * limit candidates so the answer
        // reaches the cross-encoder and can rank first.
        int limit = 2;
        List<EntityEdge> bm25 = new ArrayList<>();
        bm25.add(Make.edge("bm25-1", "Alice likes coffee"));
        bm25.add(Make.edge("bm25-2", "Alice lives in SF"));
        for (int i = 3; i < 5; i++) {
            bm25.add(Make.edge("bm25-" + i, "Alice unrelated " + i));
        }
        EntityEdge worksAtZep = Make.edge("cosine-1", "Alice works at Zep");
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeFulltext = q -> bm25;
        driver.search.edgeSimilarity = v -> Collections.singletonList(worksAtZep);
        FakeCrossEncoder crossEncoder = new FakeCrossEncoder(p -> p.equals(worksAtZep.getFact()) ? 0.99 : 0.1);

        ScoredResults<EntityEdge> result = SearchEngine.edgeSearch(driver, crossEncoder, "Where does Alice work?",
                new float[] {0.1f, 0.2f, 0.3f}, null, CONFIG, SearchFilters.NONE, limit);

        assertTrue(crossEncoder.rankedPassages.contains(worksAtZep.getFact()));
        assertTrue(crossEncoder.rankedPassages.size() <= 2 * limit);
        assertEquals(worksAtZep.getUuid(), result.getItems().get(0).getUuid());
        assertEquals("Alice works at Zep", result.getItems().get(0).getFact());
        assertEquals(limit, result.getItems().size());
        assertEquals(limit, result.getScores().size());
    }
}
