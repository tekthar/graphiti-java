// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/Conformance/GraphDriverConformanceTests.Episodes.cs (no
// upstream counterpart).

package com.tekthar.graphiti.driver.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.SagaNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Episode retrieval and saga lookups. Part of {@link DriverConformanceSuite}. */
public abstract class EpisodeConformance extends LookupConformance {
    private static final int DEFAULT_LAST_N = 3;

    private static EpisodicNode episodeAt(String group, String name, OffsetDateTime validAt) {
        return episode(group, name, e -> e.setValidAt(validAt));
    }

    private static EpisodicNode episodeAt(String group, String name, OffsetDateTime validAt, EpisodeType source) {
        return episode(group, name, e -> {
            e.setValidAt(validAt);
            e.setSource(source);
        });
    }

    private static EpisodicNode episodeAt(String group, String name, OffsetDateTime validAt,
            OffsetDateTime createdAt) {
        return episode(group, name, e -> {
            e.setValidAt(validAt);
            e.setCreatedAt(createdAt);
        });
    }

    private EpisodeNodeOperations episodes() {
        return driver().episodeNodeOps();
    }

    @Test
    public void retrieveEpisodesReturnsTheLatestNBeforeTheReferenceTimeOldestFirst() {
        String group = newGroup();
        List<EpisodicNode> episodes = new ArrayList<>();
        for (int d = 1; d <= 5; d++) {
            episodes.add(episodeAt(group, "day " + d, day(d)));
        }
        save(episodes.toArray(new EpisodicNode[0]));

        List<EpisodicNode> result = episodes().retrieveEpisodes(day(4), 2, List.of(group), null, null);
        assertEquals(nodeIds(episodes.get(2), episodes.get(3)), nodeIds(result));
        assertEpisode(episodes.get(3), result.get(1));

        // The reference time is inclusive, and fewer episodes than asked for is fine.
        assertEquals(nodeIds(episodes.subList(0, 4)),
                nodeIds(episodes().retrieveEpisodes(day(4), 10, List.of(group), null, null)));
        assertEquals(nodeIds(episodes.subList(2, 5)),
                nodeIds(episodes().retrieveEpisodes(day(9), DEFAULT_LAST_N, List.of(group), null, null)));
        assertTrue(episodes().retrieveEpisodes(day(1).minusMinutes(1), DEFAULT_LAST_N, List.of(group), null, null)
                .isEmpty());

        // Offsets do not matter: the comparison is on the instant.
        OffsetDateTime sameInstant = day(4).withOffsetSameInstant(ZoneOffset.ofHours(5));
        assertEquals(nodeIds(episodes.get(2), episodes.get(3)),
                nodeIds(episodes().retrieveEpisodes(sameInstant, 2, List.of(group), null, null)));
    }

    @Test
    public void retrieveEpisodesFiltersByGroupAndSource() {
        String group = newGroup();
        String otherGroup = newGroup();
        EpisodicNode message = episodeAt(group, "message", day(1), EpisodeType.MESSAGE);
        EpisodicNode text = episodeAt(group, "text", day(2), EpisodeType.TEXT);
        EpisodicNode json = episodeAt(group, "json", day(3), EpisodeType.JSON);
        EpisodicNode otherText = episodeAt(otherGroup, "other text", day(4), EpisodeType.TEXT);
        save(message, text, json, otherText);

        assertEquals(nodeIds(message, text, json),
                nodeIds(episodes().retrieveEpisodes(day(9), 10, List.of(group), null, null)));
        assertEquals(nodeIds(message, text, json, otherText),
                nodeIds(episodes().retrieveEpisodes(day(9), 10, List.of(group, otherGroup), null, null)));
        assertEquals(nodeIds(text, otherText), nodeIds(episodes().retrieveEpisodes(day(9), 10,
                List.of(group, otherGroup), EpisodeType.TEXT, null)));
        assertEquals(nodeIds(json),
                nodeIds(episodes().retrieveEpisodes(day(9), 10, List.of(group), EpisodeType.JSON, null)));
        assertTrue(episodes().retrieveEpisodes(day(9), 10, List.of(group), EpisodeType.FACT_TRIPLE, null).isEmpty());
    }

    @Test
    public void retrieveEpisodesFiltersBySagaName() {
        String group = newGroup();
        String otherGroup = newGroup();
        String sagaName = "chat " + uniqueWord();
        SagaNode saga = saga(group, sagaName);
        SagaNode otherSaga = saga(group, "other " + uniqueWord());
        SagaNode sameNameElsewhere = saga(otherGroup, sagaName);
        save(saga, otherSaga, sameNameElsewhere);

        EpisodicNode e1 = episodeAt(group, "one", day(1));
        EpisodicNode e2 = episodeAt(group, "two", day(2));
        EpisodicNode e3 = episodeAt(group, "three", day(3));
        EpisodicNode e4 = episodeAt(group, "four", day(4), EpisodeType.MESSAGE);
        EpisodicNode elsewhere = episodeAt(otherGroup, "elsewhere", day(2));
        save(e1, e2, e3, e4, elsewhere);
        save(hasEpisode(group, saga, e1), hasEpisode(group, saga, e3), hasEpisode(group, saga, e4),
                hasEpisode(group, otherSaga, e2), hasEpisode(otherGroup, sameNameElsewhere, elsewhere));

        assertEquals(nodeIds(e1, e3, e4),
                nodeIds(episodes().retrieveEpisodes(day(9), 10, List.of(group), null, sagaName)));
        assertEquals(nodeIds(e3, e4),
                nodeIds(episodes().retrieveEpisodes(day(9), 2, List.of(group), null, sagaName)));
        assertEquals(nodeIds(e1, e3),
                nodeIds(episodes().retrieveEpisodes(day(3), 10, List.of(group), null, sagaName)));
        assertEquals(nodeIds(e4), nodeIds(episodes().retrieveEpisodes(day(9), 10, List.of(group),
                EpisodeType.MESSAGE, sagaName)));
        assertEquals(nodeIds(elsewhere),
                nodeIds(episodes().retrieveEpisodes(day(9), 10, List.of(otherGroup), null, sagaName)));

        // As upstream, the saga is looked up in the first group only, and without group ids nothing matches.
        assertEquals(nodeIds(e1, e3, e4),
                nodeIds(episodes().retrieveEpisodes(day(9), 10, List.of(group, otherGroup), null, sagaName)));
        assertEquals(nodeIds(elsewhere),
                nodeIds(episodes().retrieveEpisodes(day(9), 10, List.of(otherGroup, group), null, sagaName)));
        assertTrue(episodes().retrieveEpisodes(day(9), 10, null, null, sagaName).isEmpty());
        assertTrue(episodes().retrieveEpisodes(day(9), 10, List.of(), null, sagaName).isEmpty());
        assertTrue(episodes().retrieveEpisodes(day(9), 10, List.of(group), null, "no such saga " + uniqueWord())
                .isEmpty());
    }

    @Test
    public void retrieveEpisodesWithNoGroupIdsSearchesEveryGroup() {
        if (!isIsolated()) {
            return;
        }

        String group = newGroup();
        String otherGroup = newGroup();
        EpisodicNode a = episodeAt(group, "a", day(1));
        EpisodicNode b = episodeAt(otherGroup, "b", day(2));
        save(a, b);

        assertEquals(nodeIds(a, b), nodeIds(episodes().retrieveEpisodes(day(9), DEFAULT_LAST_N, null, null, null)));
        assertEquals(nodeIds(a, b),
                nodeIds(episodes().retrieveEpisodes(day(9), DEFAULT_LAST_N, List.of(), null, null)));
    }

    @Test
    public void getBySagaReturnsTheSagaEpisodesOldestFirst() {
        String group = newGroup();
        SagaNode saga = saga(group, "saga");
        SagaNode otherSaga = saga(group, "other");
        save(saga, otherSaga);

        // Ordered by created time, then valid time.
        EpisodicNode first = episodeAt(group, "first", day(5), day(1));
        EpisodicNode secondA = episodeAt(group, "second a", day(2), day(2));
        EpisodicNode secondB = episodeAt(group, "second b", day(3), day(2));
        EpisodicNode third = episodeAt(group, "third", day(1), day(3));
        EpisodicNode notInSaga = episode(group, "not in saga", e -> e.setCreatedAt(day(2)));
        save(third, secondB, first, secondA, notInSaga);
        save(hasEpisode(group, saga, third), hasEpisode(group, saga, secondB), hasEpisode(group, saga, first),
                hasEpisode(group, saga, secondA), hasEpisode(group, otherSaga, notInSaga));

        List<EpisodicNode> all = episodes().getBySaga(saga.getUuid(), null);
        assertEquals(nodeIds(first, secondA, secondB, third), nodeIds(all));
        assertEpisode(first, all.get(0));

        // Created strictly after.
        assertEquals(nodeIds(third), nodeIds(episodes().getBySaga(saga.getUuid(), day(2))));
        assertEquals(nodeIds(secondA, secondB, third),
                nodeIds(episodes().getBySaga(saga.getUuid(), day(1).plusNanos(1_000_000))));
        assertTrue(episodes().getBySaga(saga.getUuid(), day(3)).isEmpty());
        assertTrue(episodes().getBySaga(newUuid(), null).isEmpty());
    }

    @Test
    public void sagasCanBeFoundByNameWithinAGroup() {
        String group = newGroup();
        String otherGroup = newGroup();
        SagaNode saga = saga(group, "Support chat");
        SagaNode other = saga(group, "Sales chat");
        SagaNode elsewhere = saga(otherGroup, "Support chat");
        save(saga, other, elsewhere);

        SagaNode found = driver().sagaNodeOps().getByName("Support chat", group);
        assertNotNull(found);
        assertSaga(saga, found);
        SagaNode foundElsewhere = driver().sagaNodeOps().getByName("Support chat", otherGroup);
        assertEquals(elsewhere.getUuid(), foundElsewhere == null ? null : foundElsewhere.getUuid());
        assertNull(driver().sagaNodeOps().getByName("Sales chat", otherGroup));
        assertNull(driver().sagaNodeOps().getByName("support chat", group));
        assertNull(driver().sagaNodeOps().getByName("Unknown", group));
    }

    @Test
    public void previousSagaEpisodeIsTheLatestOtherEpisode() {
        String group = newGroup();
        SagaNode saga = saga(group, "saga");
        save(saga);
        EpisodicNode early = episodeAt(group, "early", day(1), day(9));
        EpisodicNode lateA = episodeAt(group, "late a", day(5), day(1));
        EpisodicNode lateB = episodeAt(group, "late b", day(5), day(2));
        EpisodicNode current = episodeAt(group, "current", day(6), day(3));
        EpisodicNode outside = episodeAt(group, "outside", day(8));
        save(early, lateA, lateB, current, outside);
        save(hasEpisode(group, saga, early), hasEpisode(group, saga, lateA), hasEpisode(group, saga, lateB),
                hasEpisode(group, saga, current));

        // By valid time, then created time, both descending.
        assertEquals(lateB.getUuid(), driver().sagaNodeOps().getPreviousEpisodeUuid(saga.getUuid(),
                current.getUuid()));
        assertEquals(current.getUuid(), driver().sagaNodeOps().getPreviousEpisodeUuid(saga.getUuid(),
                lateB.getUuid()));

        SagaNode lonely = saga(group, "lonely");
        save(lonely);
        EpisodicNode only = episode(group, "only");
        save(only);
        save(hasEpisode(group, lonely, only));
        assertNull(driver().sagaNodeOps().getPreviousEpisodeUuid(lonely.getUuid(), only.getUuid()));
        assertNull(driver().sagaNodeOps().getPreviousEpisodeUuid(newUuid(), only.getUuid()));
    }
}
