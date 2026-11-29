// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/GraphDataOperationsTests.cs.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.EdgeTestData.episode;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class GraphDataOperationsTest {
    private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private static List<String> uuids(List<EpisodicNode> episodes) {
        return episodes.stream().map(EpisodicNode::getUuid).collect(Collectors.toList());
    }

    @Test
    void retrieveEpisodesReturnsTheLastNOldestFirst() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        for (int i = 0; i < 5; i++) {
            driver.episodeNodeOps().save(episode("e" + i, "content " + i, T0.plusDays(i)));
        }
        driver.episodeNodeOps().save(episode("other", "other group", T0, "group_2"));

        List<EpisodicNode> episodes = GraphDataOperations.retrieveEpisodes(driver, T0.plusDays(3),
                Collections.singletonList("group_1"));

        assertEquals(GraphDataOperations.EPISODE_WINDOW_LEN, episodes.size());
        assertEquals(Arrays.asList("e1", "e2", "e3"), uuids(episodes));
    }

    @Test
    void clearDataDeletesOnlyTheGivenGroups() {
        InMemoryGraphDriver driver = new InMemoryGraphDriver();
        driver.episodeNodeOps().save(episode("a", "Episode content", null, "g1"));
        driver.episodeNodeOps().save(episode("b", "Episode content", null, "g2"));

        GraphDataOperations.clearData(driver, Collections.singletonList("g1"));
        assertEquals(Collections.singletonList("b"),
                uuids(driver.episodeNodeOps().getByGroupIds(Arrays.asList("g1", "g2"))));

        GraphDataOperations.clearData(driver);
        assertTrue(driver.episodeNodeOps().getByGroupIds(Arrays.asList("g1", "g2")).isEmpty());
    }
}
