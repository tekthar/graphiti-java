// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/search/test_episode_mentions_reranker.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Regression coverage for upstream #1342: the reranker must sort by descending mention count. */
class EpisodeMentionsRerankerTest {
    private static FakeGraphDriver driverWithCounts(Object... uuidsAndCounts) {
        FakeGraphDriver driver = new FakeGraphDriver();
        for (int i = 0; i < uuidsAndCounts.length; i += 2) {
            driver.graph.mentionCounts.put((String) uuidsAndCounts[i], (Integer) uuidsAndCounts[i + 1]);
        }
        return driver;
    }

    private static List<List<String>> lists(List<String>... lists) {
        return Arrays.asList(lists);
    }

    @Test
    @SuppressWarnings("unchecked")
    void ordersByDescendingMentions() {
        FakeGraphDriver driver = driverWithCounts("low", 1, "high", 10, "mid", 5);

        ScoredUuids result = SearchUtils.episodeMentionsReranker(driver, lists(Arrays.asList("low", "high", "mid")));

        assertEquals(Arrays.asList("high", "mid", "low"), result.getUuids());
        assertEquals(Arrays.asList(10.0, 5.0, 1.0), result.getScores());
    }

    @Test
    @SuppressWarnings("unchecked")
    void unmentionedNodesRankLast() {
        FakeGraphDriver driver = driverWithCounts("mentioned", 3);

        ScoredUuids result = SearchUtils.episodeMentionsReranker(driver,
                lists(Arrays.asList("mentioned", "unmentioned")), 0);

        assertEquals(Arrays.asList("mentioned", "unmentioned"), result.getUuids());
        assertEquals(Arrays.asList(3.0, 0.0), result.getScores());
    }

    @Test
    @SuppressWarnings("unchecked")
    void minScoreFiltersUnmentionedNodes() {
        FakeGraphDriver driver = driverWithCounts("mentioned", 3);

        ScoredUuids result = SearchUtils.episodeMentionsReranker(driver,
                lists(Arrays.asList("mentioned", "unmentioned")), 1);

        assertEquals(Collections.singletonList("mentioned"), result.getUuids());
        assertEquals(Collections.singletonList(3.0), result.getScores());
    }

    @Test
    @SuppressWarnings("unchecked")
    void allUnmentionedReturnsEmptyWhenFiltered() {
        FakeGraphDriver driver = driverWithCounts();

        ScoredUuids result = SearchUtils.episodeMentionsReranker(driver, lists(Arrays.asList("a", "b")), 1);

        assertTrue(result.getUuids().isEmpty());
        assertTrue(result.getScores().isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void tiesKeepTheRrfOrder() {
        FakeGraphDriver driver = driverWithCounts("a", 2, "b", 2, "c", 2);

        ScoredUuids result = SearchUtils.episodeMentionsReranker(driver,
                lists(Arrays.asList("c", "a"), Arrays.asList("b", "a")));

        // RRF: a = 1/2 + 1/2 = 1, c = 1, b = 1; ties keep first-seen order (c, a, b) and then a stable sort.
        assertEquals(Arrays.asList("c", "a", "b"), result.getUuids());
        assertEquals(1, driver.graph.countEpisodeMentionsCalls.size());
        assertEquals(Arrays.asList("c", "a", "b"), driver.graph.countEpisodeMentionsCalls.get(0));
    }
}
