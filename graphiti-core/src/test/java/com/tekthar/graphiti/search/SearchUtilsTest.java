// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/search/search_utils_test.py (Graphiti v0.31.2), by way of graphiti-net. The tests after the
// hybrid node search ones are graphiti-net's and cover graphiti_core/search/search_utils.py.

package com.tekthar.graphiti.search;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.FakeGraphDriver.Call;
import com.tekthar.graphiti.search.SearchFakes.Make;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SearchUtilsTest {
    @SafeVarargs
    private static <T> List<List<T>> lists(List<T>... lists) {
        return Arrays.asList(lists);
    }

    @Test
    void hybridNodeSearchDeduplication() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = query -> query.equals("Alice")
                ? Collections.singletonList(Make.node("1", "Alice"))
                : Collections.singletonList(Make.node("2", "Bob"));
        driver.search.nodeSimilarity = vector -> vector[0] == 0.1f
                ? Collections.singletonList(Make.node("1", "Alice"))
                : Collections.singletonList(Make.node("3", "Charlie"));

        List<EntityNode> results = SearchUtils.hybridNodeSearch(Arrays.asList("Alice", "Bob"),
                Arrays.asList(new float[] {0.1f, 0.2f, 0.3f}, new float[] {0.4f, 0.5f, 0.6f}), driver,
                SearchFilters.NONE);

        assertEquals(3, results.size());
        assertEquals(new HashSet<>(Arrays.asList("1", "2", "3")),
                results.stream().map(EntityNode::getUuid).collect(Collectors.toSet()));
        assertEquals(new HashSet<>(Arrays.asList("Alice", "Bob", "Charlie")),
                results.stream().map(EntityNode::getName).collect(Collectors.toSet()));
        assertEquals(2, driver.search.callCount("nodeFulltextSearch"));
        assertEquals(2, driver.search.callCount("nodeSimilaritySearch"));
    }

    @Test
    void hybridNodeSearchEmptyResults() {
        FakeGraphDriver driver = new FakeGraphDriver();

        List<EntityNode> results = SearchUtils.hybridNodeSearch(Collections.singletonList("NonExistent"),
                Collections.singletonList(new float[] {0.1f, 0.2f, 0.3f}), driver, SearchFilters.NONE);

        assertTrue(results.isEmpty());
    }

    @Test
    void hybridNodeSearchOnlyFulltext() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = q -> Collections.singletonList(Make.node("1", "Alice"));

        List<EntityNode> results = SearchUtils.hybridNodeSearch(Collections.singletonList("Alice"),
                Collections.<float[]>emptyList(), driver, SearchFilters.NONE);

        assertEquals(1, results.size());
        assertEquals("Alice", results.get(0).getName());
        assertEquals(1, driver.search.callCount("nodeFulltextSearch"));
        assertEquals(0, driver.search.callCount("nodeSimilaritySearch"));
    }

    @ParameterizedTest
    @CsvSource({"1, 4", "2, 3"})
    void hybridNodeSearchAppliesTwiceTheLimitPerMethod(int limit, int expectedCount) {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = q -> Arrays.asList(Make.node("1", "Alice"), Make.node("2", "Bob"));
        driver.search.nodeSimilarity = v -> limit == 1
                ? Arrays.asList(Make.node("3", "Charlie"), Make.node("4", "David"))
                : Arrays.asList(Make.node("1", "Alice"), Make.node("3", "Charlie"));

        List<EntityNode> results = SearchUtils.hybridNodeSearch(Collections.singletonList("Test"),
                Collections.singletonList(new float[] {0.1f, 0.2f, 0.3f}), driver, SearchFilters.NONE,
                Collections.singletonList("1"), limit, null, CancellationToken.NONE);

        // The limit applies per search method before deduplication; the hybrid search itself does not cut.
        assertEquals(expectedCount, results.size());
        Call fulltext = driver.search.single("nodeFulltextSearch");
        assertEquals("Test", fulltext.arg(0));
        assertEquals(Collections.singletonList("1"), fulltext.arg(2));
        assertEquals(2 * limit, fulltext.arg(3));
        Call similarity = driver.search.single("nodeSimilaritySearch");
        assertEquals(2 * limit, similarity.arg(3));
        assertEquals(SearchDefaults.DEFAULT_MIN_SCORE, similarity.arg(4));
    }

    @Test
    void cosineSimilarityMatchesNumpy() {
        assertEquals(1.0, SearchUtils.calculateCosineSimilarity(new float[] {1, 2, 3}, new float[] {2, 4, 6}), 1e-12);
        assertEquals(0.0, SearchUtils.calculateCosineSimilarity(new float[] {1, 0}, new float[] {0, 1}), 1e-12);
        assertEquals(-1.0, SearchUtils.calculateCosineSimilarity(new float[] {1, 1}, new float[] {-1, -1}), 1e-12);
        assertEquals(0.0, SearchUtils.calculateCosineSimilarity(new float[] {0, 0}, new float[] {1, 1}));
        assertEquals(32.0 / (Math.sqrt(14) * Math.sqrt(77)),
                SearchUtils.calculateCosineSimilarity(new float[] {1, 2, 3}, new float[] {4, 5, 6}), 1e-12);
    }

    @Test
    void rrfSumsReciprocalRanksAndKeepsFirstSeenOrderOnTies() {
        ScoredUuids result = SearchUtils.rrf(lists(Arrays.asList("a", "b", "c"), Arrays.asList("b", "d")));

        // a: 1, b: 1/2 + 1, c: 1/3, d: 1/2.
        assertEquals(Arrays.asList("b", "a", "d", "c"), result.getUuids());
        assertEquals(Arrays.asList(1.5, 1.0, 0.5, 1.0 / 3), result.getScores());

        ScoredUuids tied = SearchUtils.rrf(lists(Collections.singletonList("x"), Collections.singletonList("y"),
                Collections.singletonList("z")));
        assertEquals(Arrays.asList("x", "y", "z"), tied.getUuids());
    }

    @Test
    void rrfDropsScoresBelowMinScore() {
        ScoredUuids result = SearchUtils.rrf(lists(Arrays.asList("a", "b", "c")), 0.5);

        assertEquals(Arrays.asList("a", "b"), result.getUuids());
        assertEquals(Arrays.asList(1.0, 0.5), result.getScores());
    }

    @Test
    void mmrUsesLambdaMinusOneTimesMaxSimilarity() {
        // a and b are identical; c is orthogonal to both. The query leans towards a/b.
        Map<String, float[]> candidates = new LinkedHashMap<>();
        candidates.put("a", new float[] {1, 0});
        candidates.put("b", new float[] {2, 0});
        candidates.put("c", new float[] {0, 3});

        ScoredUuids result = SearchUtils.maximalMarginalRelevance(new float[] {0.8f, 0.6f}, candidates, 0.5);

        // a, b: 0.5 * 0.8 + (0.5 - 1) * 1 = -0.1; c: 0.5 * 0.6 + (0.5 - 1) * 0 = 0.3.
        assertEquals(Arrays.asList("c", "a", "b"), result.getUuids());
        assertEquals(0.3, result.getScores().get(0), 1e-6);
        assertEquals(-0.1, result.getScores().get(1), 1e-6);
        assertEquals(-0.1, result.getScores().get(2), 1e-6);
    }

    @Test
    void mmrWithLambdaOneIsPureRelevanceAndMinScoreFilters() {
        Map<String, float[]> candidates = new LinkedHashMap<>();
        candidates.put("a", new float[] {1, 0});
        candidates.put("b", new float[] {0, 1});

        ScoredUuids result = SearchUtils.maximalMarginalRelevance(new float[] {0.2f, 0.9f}, candidates, 1, 0.5);

        assertEquals(Collections.singletonList("b"), result.getUuids());
        assertEquals(0.9, result.getScores().get(0), 1e-6);
    }

    @Test
    void mmrDefaultMinScoreKeepsNegativeScores() {
        Map<String, float[]> candidates = new LinkedHashMap<>();
        candidates.put("a", new float[] {-1, 0});

        ScoredUuids result = SearchUtils.maximalMarginalRelevance(new float[] {1f, 0f}, candidates);

        assertEquals(Collections.singletonList("a"), result.getUuids());
        assertEquals(-0.5, result.getScores().get(0), 1e-6);
    }

    @Test
    void nodeDistanceRerankerPutsCentreFirstThenNeighboursThenOthers() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.connect("center", "n2");
        driver.search.connect("n4", "center");

        ScoredUuids result = SearchUtils.nodeDistanceReranker(driver,
                Arrays.asList("n1", "n2", "center", "n3", "n4"), "center");

        assertEquals(Arrays.asList("center", "n2", "n4", "n1", "n3"), result.getUuids());
        assertEquals(Arrays.asList(10.0, 1.0, 1.0, 0.0, 0.0), result.getScores());
        assertEquals(1, driver.search.calls().size());
        assertEquals(Arrays.asList("n1", "n2", "n3", "n4"), driver.search.calls().get(0).arg(1));
    }

    @Test
    void nodeDistanceRerankerMinScoreDropsNonNeighbours() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.connect("center", "n2");

        ScoredUuids result = SearchUtils.nodeDistanceReranker(driver, Arrays.asList("n1", "n2"), "center", 0.5);

        assertEquals(Collections.singletonList("n2"), result.getUuids());
        assertEquals(Collections.singletonList(1.0), result.getScores());
    }

    @Test
    void nodeDistanceRerankerWithoutCentreInCandidates() {
        FakeGraphDriver driver = new FakeGraphDriver();

        ScoredUuids result = SearchUtils.nodeDistanceReranker(driver, Collections.singletonList("n1"), "center");

        assertEquals(Collections.singletonList("n1"), result.getUuids());
        assertEquals(Collections.singletonList(0.0), result.getScores());
    }

    @Test
    void getEmbeddingsSkipsMissingAndLeavesRecordsUnchanged() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.entityEdges.embeddings.put("e1", new float[] {1, 2});
        EntityEdge e1 = Make.edge("e1", "fact 1");
        EntityEdge e2 = Make.edge("e2", "fact 2");

        Map<String, float[]> embeddings = SearchUtils.getEmbeddingsForEdges(driver, Arrays.asList(e1, e2));

        assertEquals(Collections.singletonList("e1"), new java.util.ArrayList<>(embeddings.keySet()));
        assertArrayEquals(new float[] {1f, 2f}, embeddings.get("e1"));
        assertNull(e1.getFactEmbedding());

        driver.entityNodes.embeddings.put("n1", new float[] {3});
        Map<String, float[]> nodeEmbeddings =
                SearchUtils.getEmbeddingsForNodes(driver, Collections.singletonList(Make.node("n1")));
        assertArrayEquals(new float[] {3f}, nodeEmbeddings.get("n1"));

        driver.communityNodes.embeddings.put("c1", new float[] {4});
        CommunityNode community = Make.community("c1", "c");
        Map<String, float[]> communityEmbeddings =
                SearchUtils.getEmbeddingsForCommunities(driver, Collections.singletonList(community));
        assertArrayEquals(new float[] {4f}, communityEmbeddings.get("c1"));
        assertNull(community.getNameEmbedding());
    }

    @Test
    void getEpisodesByMentionsCutsEpisodeIdsToLimit() {
        FakeGraphDriver driver = new FakeGraphDriver();
        for (String uuid : new String[] {"ep1", "ep2", "ep3"}) {
            driver.episodeNodes.episodes.put(uuid, Make.episode(uuid, uuid));
        }

        List<EpisodicNode> episodes = SearchUtils.getEpisodesByMentions(driver, Collections.<EntityNode>emptyList(),
                Arrays.asList(Make.edgeWithEpisodes("e1", "f", "ep1", "ep2"), Make.edgeWithEpisodes("e2", "f", "ep3")),
                2);

        assertEquals(Arrays.asList("ep1", "ep2"),
                episodes.stream().map(EpisodicNode::getUuid).collect(Collectors.toList()));
        assertEquals(1, driver.episodeNodes.getByUuidsCalls.size());
        assertEquals(Arrays.asList("ep1", "ep2"), driver.episodeNodes.getByUuidsCalls.get(0));
    }

    @Test
    void mentionedNodesAndCommunitiesDelegateToTheDriver() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.graph.mentionedNodes = e -> Collections.singletonList(Make.node("n1"));
        driver.graph.communitiesByNodes = n -> Collections.singletonList(Make.community("c1", "c"));

        List<EntityNode> nodes = SearchUtils.getMentionedNodes(driver, Collections.<EpisodicNode>emptyList());
        assertEquals(1, nodes.size());
        assertEquals("n1", nodes.get(0).getUuid());
        List<CommunityNode> communities =
                SearchUtils.getCommunitiesByNodes(driver, Collections.<EntityNode>emptyList());
        assertEquals(1, communities.size());
        assertEquals("c1", communities.get(0).getUuid());
    }

    @Test
    void fulltextQueriesAtTheWordLimitReturnNothingWithoutCallingTheDriver() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeFulltext = q -> Collections.singletonList(Make.edge("e1", "f"));
        String longQuery = String.join(" ", Collections.nCopies(127, "word"));

        assertEquals(1, SearchUtils.edgeFulltextSearch(driver, longQuery, SearchFilters.NONE, null,
                SearchDefaults.RELEVANT_SCHEMA_LIMIT).size());
        assertTrue(SearchUtils.edgeFulltextSearch(driver, longQuery, SearchFilters.NONE,
                Collections.singletonList("g1"), SearchDefaults.RELEVANT_SCHEMA_LIMIT).isEmpty());
        assertEquals(1, driver.search.callCount("edgeFulltextSearch"));
        assertTrue(SearchUtils.isFulltextQueryTooLong(String.join(" ", Collections.nCopies(128, "w")), null));
        // Trailing spaces count as words, as Python's str.split(' ').
        assertTrue(SearchUtils.isFulltextQueryTooLong("w" + String.join("", Collections.nCopies(127, " ")), null));
    }

    @Test
    void bfsWithoutOriginsReturnsNothingWithoutCallingTheDriver() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeBfs = o -> Collections.singletonList(Make.edge("e1", "f"));

        assertTrue(SearchUtils.edgeBfsSearch(driver, null, 3, SearchFilters.NONE, null, 10).isEmpty());
        assertTrue(SearchUtils.edgeBfsSearch(driver, Collections.<String>emptyList(), 3, SearchFilters.NONE, null, 10)
                .isEmpty());
        assertTrue(SearchUtils.nodeBfsSearch(driver, null, SearchFilters.NONE, 3, null, 10).isEmpty());
        assertTrue(driver.search.calls().isEmpty());
        assertEquals(1, SearchUtils.edgeBfsSearch(driver, Collections.singletonList("n1"), 3, SearchFilters.NONE,
                null, 10).size());
    }
}
