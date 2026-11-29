// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Search/EpisodeAccessFilterTests.cs (a graphiti-net
// addition).

package com.tekthar.graphiti.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFakes.FakeEmbedder;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/** The episode access filter (graphiti-net extension), against the in-memory driver. */
class EpisodeAccessFilterTest {
    private static final String NEEDS_IN_MEMORY = "needs InMemoryGraphDriver; enabled after merge";
    private static final String IN_MEMORY_DRIVER = "com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver";
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final List<String> READABLE = Arrays.asList("ep-public", "ep-other");

    private GraphDriver driver;

    @AfterEach
    void closeDriver() {
        if (driver != null) {
            driver.close();
        }
    }

    // Created by name so this class compiles before the in-memory driver is merged; replace with a direct
    // constructor call once it is.
    private GraphDriver inMemoryDriver() throws ReflectiveOperationException {
        driver = (GraphDriver) Class.forName(IN_MEMORY_DRIVER).getDeclaredConstructor().newInstance();
        return driver;
    }

    private static final class Filter implements EpisodeAccessFilter {
        private final Set<String> readable;
        private final EntityVisibility visibility;
        final List<Collection<String>> calls = Collections.synchronizedList(new ArrayList<>());

        Filter(Collection<String> readable) {
            this(readable, EntityVisibility.ALL_MENTIONS_READABLE);
        }

        Filter(Collection<String> readable, EntityVisibility visibility) {
            this.readable = new HashSet<>(readable);
            this.visibility = visibility;
        }

        @Override
        public EntityVisibility getEntityVisibility() {
            return visibility;
        }

        @Override
        public Set<String> getReadableEpisodeUuids(Collection<String> episodeUuids,
                CancellationToken cancellationToken) {
            calls.add(episodeUuids);
            Set<String> result = new LinkedHashSet<>();
            for (String uuid : episodeUuids) {
                if (readable.contains(uuid)) {
                    result.add(uuid);
                }
            }
            return result;
        }
    }

    private static EpisodicNode episode(String uuid, String group, String content) {
        EpisodicNode episode = new EpisodicNode(uuid, group, EpisodeType.TEXT, "test", content, NOW);
        episode.setUuid(uuid);
        return episode;
    }

    private static EntityNode entity(String uuid, String group, String name) {
        EntityNode node = new EntityNode(name, group);
        node.setUuid(uuid);
        node.setCreatedAt(NOW);
        return node;
    }

    private static EpisodicEdge mention(String episode, String entity, String group) {
        return new EpisodicEdge(group, episode, entity, NOW);
    }

    private static EntityEdge fact(String uuid, String group, String source, String target, String fact,
            String... episodes) {
        EntityEdge edge = new EntityEdge(group, source, target, NOW, "RELATES_TO", fact);
        edge.setUuid(uuid);
        edge.setEpisodes(new ArrayList<>(Arrays.asList(episodes)));
        return edge;
    }

    /**
     * Two groups. In g1, "ep-secret" is unreadable. The hidden records match the query best, so a filter applied after
     * the limit would return too few results.
     */
    private void seed() throws ReflectiveOperationException {
        List<EpisodicNode> episodes = Arrays.asList(
                episode("ep-public", "g1", "alpha report"),
                episode("ep-secret", "g1", "alpha alpha alpha secret"),
                episode("ep-other", "g2", "alpha notes"));
        List<EntityNode> entities = Arrays.asList(
                entity("alice", "g1", "alpha Alice"),
                entity("bob", "g1", "alpha alpha alpha Bob"),
                entity("carol", "g1", "alpha Carol"),
                entity("dave", "g2", "alpha Dave"));
        List<EpisodicEdge> mentions = Arrays.asList(
                mention("ep-public", "alice", "g1"),
                mention("ep-secret", "alice", "g1"),
                mention("ep-secret", "bob", "g1"),
                mention("ep-public", "carol", "g1"),
                mention("ep-other", "dave", "g2"));
        List<EntityEdge> facts = Arrays.asList(
                fact("f-secret", "g1", "alice", "bob", "alpha alpha alpha Alice met Bob", "ep-secret"),
                fact("f-mixed", "g1", "alice", "carol", "alpha alpha Alice told Carol", "ep-public", "ep-secret"),
                fact("f-public", "g1", "alice", "carol", "alpha Alice knows Carol", "ep-public"),
                fact("f-other", "g2", "dave", "dave", "alpha Dave writes notes", "ep-other"),
                fact("f-orphan", "g1", "carol", "alice", "alpha alpha Carol orphan fact"));
        inMemoryDriver().addNodesAndEdgesBulk(episodes, mentions, entities, facts);
    }

    private static final SearchConfig BM25_CONFIG = SearchConfig.builder()
            .edgeConfig(EdgeSearchConfig.of(EdgeSearchMethod.BM25))
            .nodeConfig(NodeSearchConfig.of(NodeSearchMethod.BM25))
            .episodeConfig(EpisodeSearchConfig.of(EpisodeSearchMethod.BM25))
            .communityConfig(CommunitySearchConfig.of(CommunitySearchMethod.BM25))
            .limit(2)
            .build();

    private SearchResults search(EpisodeAccessFilter filter, SearchConfig config) {
        return SearchEngine.search(driver, new FakeEmbedder(1f), null, "alpha", Arrays.asList("g1", "g2"),
                config != null ? config : BM25_CONFIG, SearchFilters.NONE, null, null, null, null, filter,
                CancellationToken.NONE);
    }

    private static <T> List<String> sorted(List<T> items, java.util.function.Function<T, String> uuid) {
        return items.stream().map(uuid).sorted().collect(Collectors.toList());
    }

    @Test
    @Disabled(NEEDS_IN_MEMORY)
    void withoutAFilterTheHiddenRecordsRankFirst() throws Exception {
        seed();

        SearchResults results = search(null, null);

        assertTrue(results.getEdges().stream().anyMatch(e -> e.getUuid().equals("f-secret")));
        assertTrue(results.getNodes().stream().anyMatch(n -> n.getUuid().equals("bob")));
        assertTrue(results.getEpisodes().stream().anyMatch(e -> e.getUuid().equals("ep-secret")));
        assertNull(results.getNodeEpisodeUuids());
    }

    @Test
    @Disabled(NEEDS_IN_MEMORY)
    void filterHidesRecordsBehindUnreadableEpisodesAndStillFillsTheLimit() throws Exception {
        seed();
        Filter filter = new Filter(READABLE);

        SearchResults results = search(filter, null);

        // Facts: f-secret and f-mixed rely on ep-secret, f-orphan has no episodes; the limit is filled from the rest.
        assertEquals(Arrays.asList("f-other", "f-public"), sorted(results.getEdges(), EntityEdge::getUuid));

        // Entities: bob is mentioned only by ep-secret, alice also by it (hidden under the default rule).
        assertEquals(Arrays.asList("carol", "dave"), sorted(results.getNodes(), EntityNode::getUuid));
        assertNotNull(results.getNodeEpisodeUuids());
        assertEquals(Collections.singletonList("ep-public"), results.getNodeEpisodeUuids().get("carol"));
        assertEquals(Collections.singletonList("ep-other"), results.getNodeEpisodeUuids().get("dave"));

        assertEquals(Arrays.asList("ep-other", "ep-public"), sorted(results.getEpisodes(), EpisodicNode::getUuid));
        assertTrue(results.getCommunities().isEmpty());
        assertEquals(results.getEdges().size(), results.getEdgeRerankerScores().size());
    }

    @Test
    @Disabled(NEEDS_IN_MEMORY)
    void anyMentionRuleShowsEntitiesWithOneReadableMention() throws Exception {
        seed();
        Filter filter = new Filter(READABLE, EntityVisibility.ANY_MENTION_READABLE);
        SearchConfig config = BM25_CONFIG.toBuilder().limit(10).edgeConfig(null).episodeConfig(null).build();

        SearchResults results = search(filter, config);

        assertEquals(Arrays.asList("alice", "carol", "dave"), sorted(results.getNodes(), EntityNode::getUuid));
        assertEquals(Collections.singletonList("ep-public"), results.getNodeEpisodeUuids().get("alice"));
    }

    @Test
    @Disabled(NEEDS_IN_MEMORY)
    void filterChecksEachScopeInOneBatch() throws Exception {
        seed();
        Filter filter = new Filter(READABLE);

        search(filter, null);

        // One call each for facts, entities and episodes; each id appears once per call.
        assertEquals(3, filter.calls.size());
        for (Collection<String> call : filter.calls) {
            assertEquals(call.size(), new HashSet<>(call).size());
        }
    }

    @Test
    void filterOverfetchesCandidates() {
        FakeGraphDriver fake = new FakeGraphDriver();
        Filter filter = new Filter(Collections.<String>emptyList());

        SearchEngine.edgeSearch(fake, null, "q", new float[] {1f}, null, EdgeSearchConfig.of(EdgeSearchMethod.BM25),
                SearchFilters.NONE, null, null, 3, 0, null, filter, CancellationToken.NONE);

        List<FakeGraphDriver.Call> calls = fake.search.calls();
        assertEquals(1, calls.size());
        assertEquals(2 * 3 * EpisodeAccess.CANDIDATE_MULTIPLIER, calls.get(0).arg(3));
    }
}
