// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Tests for the port of graphiti_core/search/search.py, search_config.py, search_config_recipes.py and
// search_helpers.py (Graphiti v0.31.2), by way of graphiti-net's SearchEngineTests. Upstream has no direct tests for
// most of this behaviour; each test states the upstream behaviour it pins.

package com.tekthar.graphiti.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.SearchRerankerException;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.search.FakeGraphDriver.Call;
import com.tekthar.graphiti.search.SearchFakes.FakeCrossEncoder;
import com.tekthar.graphiti.search.SearchFakes.FakeEmbedder;
import com.tekthar.graphiti.search.SearchFakes.Make;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SearchEngineTest {
    private static final float[] VECTOR = {0.6f, 0.8f};

    private static SearchResults search(FakeGraphDriver driver, SearchConfig config) {
        return search(driver, config, "query", null, null, null, null, null, null);
    }

    private static SearchResults search(FakeGraphDriver driver, SearchConfig config, String query,
            List<String> groupIds, String centerNodeUuid, List<String> bfsOriginNodeUuids, float[] queryVector,
            FakeEmbedder embedder, FakeCrossEncoder crossEncoder) {
        return SearchEngine.search(driver, embedder != null ? embedder : new FakeEmbedder(VECTOR), crossEncoder, query,
                groupIds, config, SearchFilters.NONE, centerNodeUuid, bfsOriginNodeUuids, queryVector, null, null,
                CancellationToken.NONE);
    }

    private static List<String> edgeUuids(List<EntityEdge> edges) {
        return edges.stream().map(EntityEdge::getUuid).collect(Collectors.toList());
    }

    private static List<String> nodeUuids(List<EntityNode> nodes) {
        return nodes.stream().map(EntityNode::getUuid).collect(Collectors.toList());
    }

    @Test
    void blankQueryReturnsEmptyResultsWithoutSearching() {
        FakeGraphDriver driver = new FakeGraphDriver();
        FakeEmbedder embedder = new FakeEmbedder(VECTOR);

        SearchResults results = search(driver, SearchConfigRecipes.COMBINED_HYBRID_SEARCH_RRF, " \n\t", null, null,
                null, null, embedder, null);

        assertTrue(results.getEdges().isEmpty());
        assertTrue(driver.search.calls().isEmpty());
        assertTrue(embedder.inputs.isEmpty());
    }

    @Test
    void queryIsEmbeddedOnceWithNewlinesReplaced() {
        FakeGraphDriver driver = new FakeGraphDriver();
        FakeEmbedder embedder = new FakeEmbedder(VECTOR);

        search(driver, SearchConfigRecipes.COMBINED_HYBRID_SEARCH_RRF, "line one\nline two", null, null, null, null,
                embedder, null);

        assertEquals(Collections.singletonList("line one line two"), embedder.inputs);
        for (String method : new String[] {
            "edgeSimilaritySearch", "nodeSimilaritySearch", "communitySimilaritySearch"}) {
            assertSame(VECTOR, driver.search.single(method).arg(0));
        }
    }

    @Test
    void givenQueryVectorSkipsTheEmbedder() {
        FakeGraphDriver driver = new FakeGraphDriver();
        FakeEmbedder embedder = new FakeEmbedder(VECTOR);
        float[] given = {1, 0};

        search(driver, SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF, "query", null, null, null, given, embedder, null);

        assertTrue(embedder.inputs.isEmpty());
        assertSame(given, driver.search.single("edgeSimilaritySearch").arg(0));
    }

    @Test
    void fulltextOnlyConfigDoesNotEmbed() {
        FakeGraphDriver driver = new FakeGraphDriver();
        FakeEmbedder embedder = new FakeEmbedder(VECTOR);
        SearchConfig config = SearchConfig.builder().edgeConfig(EdgeSearchConfig.of(EdgeSearchMethod.BM25)).build();

        search(driver, config, "query", null, null, null, null, embedder, null);

        assertTrue(embedder.inputs.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void emptyGroupIdsSearchEveryGroup(int variant) {
        List<String> groupIds = variant == 0 ? null
                : variant == 1 ? Collections.<String>emptyList() : Collections.singletonList("");
        FakeGraphDriver driver = new FakeGraphDriver();

        search(driver, SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF, "query", groupIds, null, null, null, null, null);

        assertTrue(!driver.search.calls().isEmpty());
        for (Call call : driver.search.calls()) {
            assertNull(call.arg(2));
        }
    }

    @Test
    void methodsFetchTwiceTheLimitAndResultsAreCutToTheLimit() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeFulltext = q -> {
            List<EntityEdge> edges = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                edges.add(Make.edge("e" + i, "fact " + i));
            }
            return edges;
        };
        SearchConfig config = SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF.toBuilder().limit(3).build();

        SearchResults results = search(driver, config, "query", Collections.singletonList("g1"), null, null, null,
                null, null);

        assertEquals(Arrays.asList("e0", "e1", "e2"), edgeUuids(results.getEdges()));
        assertEquals(Arrays.asList(1.0, 0.5, 1.0 / 3), results.getEdgeRerankerScores());
        Call fulltext = driver.search.single("edgeFulltextSearch");
        assertEquals(Collections.singletonList("g1"), fulltext.arg(2));
        assertEquals(6, fulltext.arg(3));
        assertEquals(SearchDefaults.DEFAULT_MIN_SCORE, driver.search.single("edgeSimilaritySearch").arg(4));
    }

    @Test
    void rerankerMinScoreDropsLowRrfScores() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = q -> Arrays.asList(Make.node("a"), Make.node("b"), Make.node("c"));
        driver.search.nodeSimilarity = v -> Collections.singletonList(Make.node("c"));
        SearchConfig config = SearchConfigRecipes.NODE_HYBRID_SEARCH_RRF.toBuilder().rerankerMinScore(0.6).build();

        SearchResults results = search(driver, config);

        // a = 1, c = 1/3 + 1, b = 1/2 (dropped).
        assertEquals(Arrays.asList("c", "a"), nodeUuids(results.getNodes()));
    }

    @Test
    void bfsWithoutOriginsExpandsFromTheOtherMethodsResults() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeFulltext = q -> Arrays.asList(Make.edge("e1", "f1", "s1"), Make.edge("e2", "f2", "s2"));
        driver.search.edgeBfs = o -> Collections.singletonList(Make.edge("e3", "f3"));
        SearchConfig config = SearchConfig.builder()
                .edgeConfig(EdgeSearchConfig.of(EdgeSearchMethod.BM25, EdgeSearchMethod.BFS)).build();

        SearchResults results = search(driver, config);

        Call bfs = driver.search.single("edgeBfsSearch");
        assertEquals(Arrays.asList("s1", "s2"), bfs.arg(0));
        assertEquals(SearchDefaults.MAX_SEARCH_DEPTH, bfs.arg(1));
        assertEquals(Arrays.asList("e1", "e3", "e2"), edgeUuids(results.getEdges()));
    }

    @Test
    void bfsWithOriginsUsesThemAndDoesNotExpand() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = q -> Collections.singletonList(Make.node("n1"));
        driver.search.nodeBfs = o -> Collections.singletonList(Make.node("n2"));
        SearchConfig config = SearchConfig.builder()
                .nodeConfig(NodeSearchConfig.of(NodeSearchMethod.BM25, NodeSearchMethod.BFS)).build();

        SearchResults results = search(driver, config, "query", null, null, Collections.singletonList("origin"), null,
                null, null);

        Call bfs = driver.search.single("nodeBfsSearch");
        assertEquals(Collections.singletonList("origin"), bfs.arg(0));
        assertEquals(Arrays.asList("n1", "n2"), nodeUuids(results.getNodes()));
    }

    @Test
    void emptyBfsOriginsDisableBfs() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = q -> Collections.singletonList(Make.node("n1"));
        SearchConfig config = SearchConfig.builder()
                .nodeConfig(NodeSearchConfig.of(NodeSearchMethod.BM25, NodeSearchMethod.BFS)).build();

        search(driver, config, "query", null, null, Collections.<String>emptyList(), null, null, null);

        assertEquals(0, driver.search.callCount("nodeBfsSearch"));
    }

    @Test
    void nodeDistanceRequiresACentreNode() {
        SearchRerankerException ex = assertThrows(SearchRerankerException.class,
                () -> search(new FakeGraphDriver(), SearchConfigRecipes.NODE_HYBRID_SEARCH_NODE_DISTANCE));
        assertEquals("No center node provided for Node Distance reranker", ex.getMessage());

        assertThrows(SearchRerankerException.class,
                () -> search(new FakeGraphDriver(), SearchConfigRecipes.EDGE_HYBRID_SEARCH_NODE_DISTANCE));
    }

    @Test
    void nodeDistanceRanksNodesByClosenessToTheCentre() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = q -> Arrays.asList(Make.node("far"), Make.node("near"), Make.node("center"));
        driver.search.connect("center", "near");

        SearchResults results = search(driver, SearchConfigRecipes.NODE_HYBRID_SEARCH_NODE_DISTANCE, "query", null,
                "center", null, null, null, null);

        assertEquals(Arrays.asList("center", "near", "far"), nodeUuids(results.getNodes()));
        assertEquals(Arrays.asList(10.0, 1.0, 0.0), results.getNodeRerankerScores());
    }

    @Test
    void edgeNodeDistanceGroupsFactsBySourceNode() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeFulltext = q -> Arrays.asList(
                Make.edge("e1", "f1", "far"),
                Make.edge("e2", "f2", "near"),
                Make.edge("e3", "f3", "far"),
                Make.edge("e4", "f4", "center"));
        driver.search.connect("near", "center");

        SearchResults results = search(driver, SearchConfigRecipes.EDGE_HYBRID_SEARCH_NODE_DISTANCE, "query", null,
                "center", null, null, null, null);

        assertEquals(Arrays.asList("e4", "e2", "e1", "e3"), edgeUuids(results.getEdges()));

        // As upstream, the scores are per source node.
        assertEquals(Arrays.asList(10.0, 1.0, 0.0), results.getEdgeRerankerScores());
    }

    @Test
    void edgeEpisodeMentionsSortsByEpisodeCountAndKeepsRrfScores() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeFulltext = q -> Arrays.asList(
                Make.edgeWithEpisodes("e1", "f1", "ep1"),
                Make.edgeWithEpisodes("e2", "f2", "ep1", "ep2", "ep3"),
                Make.edgeWithEpisodes("e3", "f3", "ep1"));

        SearchResults results = search(driver, SearchConfigRecipes.EDGE_HYBRID_SEARCH_EPISODE_MENTIONS);

        assertEquals(Arrays.asList("e2", "e1", "e3"), edgeUuids(results.getEdges()));
        assertEquals(Arrays.asList(1.0, 0.5, 1.0 / 3), results.getEdgeRerankerScores());
    }

    @Test
    void nodeEpisodeMentionsUsesTheDriverCounts() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = q -> Arrays.asList(Make.node("a"), Make.node("b"));
        driver.graph.mentionCounts.put("b", 4);
        driver.graph.mentionCounts.put("a", 1);

        SearchResults results = search(driver, SearchConfigRecipes.NODE_HYBRID_SEARCH_EPISODE_MENTIONS);

        assertEquals(Arrays.asList("b", "a"), nodeUuids(results.getNodes()));
        assertEquals(Arrays.asList(4.0, 1.0), results.getNodeRerankerScores());
    }

    @Test
    void mmrLoadsEmbeddingsAndLeavesResultsWithoutThem() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.edgeFulltext = q -> Arrays.asList(Make.edge("e1", "f1"), Make.edge("e2", "f2"),
                Make.edge("e3", "f3"));
        driver.entityEdges.embeddings.put("e1", new float[] {1, 0});
        driver.entityEdges.embeddings.put("e2", new float[] {0, 1});

        SearchResults results = search(driver,
                SearchConfigRecipes.EDGE_HYBRID_SEARCH_MMR.toBuilder().rerankerMinScore(-2).build());

        // e3 has no embedding and drops out, as upstream (its id is not in the candidate map).
        assertEquals(Arrays.asList("e2", "e1"), edgeUuids(results.getEdges()));
        for (EntityEdge edge : results.getEdges()) {
            assertNull(edge.getFactEmbedding());
        }
    }

    @Test
    void nodeCrossEncoderRanksNamesAndAppliesMinScore() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.nodeFulltext = q -> Arrays.asList(Make.node("1", "Alice"), Make.node("2", "Bob"));
        driver.search.nodeSimilarity = v -> Collections.singletonList(Make.node("3", "Carol"));
        FakeCrossEncoder crossEncoder = new FakeCrossEncoder(
                name -> name.equals("Bob") ? 0.9 : name.equals("Carol") ? 0.5 : 0.1);

        SearchResults results = search(driver,
                SearchConfigRecipes.NODE_HYBRID_SEARCH_CROSS_ENCODER.toBuilder().rerankerMinScore(0.2).build(),
                "query", null, null, null, null, null, crossEncoder);

        assertEquals(Arrays.asList("2", "3"), nodeUuids(results.getNodes()));
        assertEquals(Arrays.asList(0.9, 0.5), results.getNodeRerankerScores());
    }

    @Test
    void crossEncoderRerankerWithoutACrossEncoderThrows() {
        FakeGraphDriver driver = new FakeGraphDriver();

        assertThrows(SearchRerankerException.class,
                () -> search(driver, SearchConfigRecipes.COMMUNITY_HYBRID_SEARCH_CROSS_ENCODER));
    }

    @Test
    void episodeCrossEncoderRanksOnlyTheTopLimitContents() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.episodeFulltext = q -> {
            List<com.tekthar.graphiti.models.EpisodicNode> episodes = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                episodes.add(Make.episode("ep" + i, "content " + i));
            }
            return episodes;
        };
        FakeCrossEncoder crossEncoder = new FakeCrossEncoder(content -> content.equals("content 1") ? 1 : 0.5);
        SearchConfig config = SearchConfig.builder()
                .episodeConfig(EpisodeSearchConfig.builder()
                        .searchMethods(EpisodeSearchMethod.BM25)
                        .reranker(EpisodeReranker.CROSS_ENCODER)
                        .build())
                .limit(2)
                .build();

        SearchResults results = search(driver, config, "query", null, null, null, null, null, crossEncoder);

        assertEquals(Arrays.asList("content 0", "content 1"), crossEncoder.rankedPassages);
        assertEquals(Arrays.asList("ep1", "ep0"),
                results.getEpisodes().stream().map(e -> e.getUuid()).collect(Collectors.toList()));
    }

    @Test
    void communitySearchAlwaysRunsFulltextAndSimilarity() {
        FakeGraphDriver driver = new FakeGraphDriver();
        driver.search.communityFulltext = q -> Collections.singletonList(Make.community("c1", "one"));
        driver.search.communitySimilarity = v -> Arrays.asList(Make.community("c2", "two"),
                Make.community("c1", "one"));
        SearchConfig config = SearchConfig.builder()
                .communityConfig(CommunitySearchConfig.of(CommunitySearchMethod.BM25)).build();

        SearchResults results = search(driver, config);

        assertEquals(1, driver.search.callCount("communitySimilaritySearch"));

        // Without cosine similarity in the config, the query is not embedded and the vector is all zeros.
        float[] vector = (float[]) driver.search.single("communitySimilaritySearch").arg(0);
        for (float value : vector) {
            assertEquals(0f, value);
        }
        assertEquals(Arrays.asList("c1", "c2"),
                results.getCommunities().stream().map(c -> c.getUuid()).collect(Collectors.toList()));
    }

    @Test
    void recipesAreImmutable() {
        SearchConfig first = SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF;
        SearchConfig changed = first.toBuilder().limit(50).build();

        assertEquals(10, SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF.getLimit());
        assertEquals(50, changed.getLimit());
        assertNotSame(first, changed);
        assertEquals(3, SearchConfigRecipes.COMMUNITY_HYBRID_SEARCH_CROSS_ENCODER.getLimit());
        assertEquals(1, SearchConfigRecipes.COMBINED_HYBRID_SEARCH_MMR.getEdgeConfig().getMmrLambda());
        assertEquals(Arrays.asList(EdgeSearchMethod.BM25, EdgeSearchMethod.COSINE_SIMILARITY, EdgeSearchMethod.BFS),
                SearchConfigRecipes.COMBINED_HYBRID_SEARCH_CROSS_ENCODER.getEdgeConfig().getSearchMethods());
        assertNull(SearchConfigRecipes.NODE_HYBRID_SEARCH_RRF.getEdgeConfig());
        assertEquals(0, SearchConfigRecipes.NODE_HYBRID_SEARCH_RRF.getRerankerMinScore());
        assertThrows(UnsupportedOperationException.class,
                () -> SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF.getEdgeConfig().getSearchMethods().clear());
    }

    @Test
    void mergeConcatenatesEveryScope() {
        SearchResults a = SearchResults.builder()
                .edges(Collections.singletonList(Make.edge("e1", "f")))
                .edgeRerankerScores(Collections.singletonList(1.0))
                .nodes(Collections.singletonList(Make.node("n1")))
                .build();
        SearchResults b = SearchResults.builder()
                .edges(Collections.singletonList(Make.edge("e2", "f")))
                .edgeRerankerScores(Collections.singletonList(0.5))
                .communities(Collections.singletonList(Make.community("c", "c")))
                .build();

        SearchResults merged = SearchResults.merge(Arrays.asList(a, b));

        assertEquals(Arrays.asList("e1", "e2"), edgeUuids(merged.getEdges()));
        assertEquals(Arrays.asList(1.0, 0.5), merged.getEdgeRerankerScores());
        assertEquals(1, merged.getNodes().size());
        assertEquals(1, merged.getCommunities().size());
        assertTrue(SearchResults.merge(Collections.<SearchResults>emptyList()).getEdges().isEmpty());
    }

    @Test
    void contextStringMatchesUpstreamFormat() {
        EntityEdge edge = Make.edge("e1", "Alice works at \"Zep\"");
        edge.setValidAt(OffsetDateTime.of(2024, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC));
        EntityNode node = Make.node("n1", "Alice");
        node.setSummary("Engineer – café");
        SearchResults results = SearchResults.builder()
                .edges(Collections.singletonList(edge))
                .nodes(Collections.singletonList(node))
                .episodes(Collections.singletonList(Make.episode("ep", "line1\nline2")))
                .build();

        String context = SearchHelpers.searchResultsToContextString(results);

        String expected = "\n"
                + "    FACTS and ENTITIES represent relevant context to the current conversation.\n"
                + "    COMMUNITIES represent a cluster of closely related entities.\n"
                + "\n"
                + "    These are the most relevant facts and their valid and invalid dates. Facts are considered valid\n"
                + "    between their valid_at and invalid_at dates. Facts with an invalid_at date of \"Present\" are considered valid.\n"
                + "    <FACTS>\n"
                + "            [{\"fact\": \"Alice works at \\\"Zep\\\"\", \"valid_at\": \"2024-01-02 03:04:05+00:00\", \"invalid_at\": \"Present\"}]\n"
                + "    </FACTS>\n"
                + "    <ENTITIES>\n"
                + "            [{\"entity_name\": \"Alice\", \"summary\": \"Engineer – café\"}]\n"
                + "    </ENTITIES>\n"
                + "    <EPISODES>\n"
                + "            [{\"source_description\": \"test\", \"content\": \"line1\\nline2\"}]\n"
                + "    </EPISODES>\n"
                + "    <COMMUNITIES>\n"
                + "            []\n"
                + "    </COMMUNITIES>\n";
        assertEquals(expected, context);
    }

    @Test
    void edgeDateRangeUsesPythonDatetimeText() {
        EntityEdge edge = Make.edge("e1", "f");
        assertEquals("date unknown - present", SearchHelpers.formatEdgeDateRange(edge));

        edge.setValidAt(OffsetDateTime.of(2024, 1, 2, 3, 4, 5, 123456000, ZoneOffset.UTC));
        edge.setInvalidAt(OffsetDateTime.of(2024, 5, 6, 7, 8, 9, 0, ZoneOffset.UTC));
        assertEquals("2024-01-02 03:04:05.123456+00:00 - 2024-05-06 07:08:09+00:00",
                SearchHelpers.formatEdgeDateRange(edge));
    }
}
