// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/test_graphiti_mock.py (the parts that need no extraction), tests/test_request_scope_concurrency.py
// and tests/test_add_triplet.py (signature-level parts) (Graphiti v0.31.2), by way of graphiti-net's
// tests/GraphitiNet.Core.Tests/Graphiti/GraphitiTests.cs.

package com.tekthar.graphiti;

import static com.tekthar.graphiti.GraphitiFixture.NOW;
import static com.tekthar.graphiti.GraphitiFixture.await;
import static com.tekthar.graphiti.GraphitiFixture.create;
import static com.tekthar.graphiti.GraphitiFixture.entity;
import static com.tekthar.graphiti.GraphitiFixture.episode;
import static com.tekthar.graphiti.GraphitiFixture.fact;
import static com.tekthar.graphiti.GraphitiFixture.failure;
import static com.tekthar.graphiti.GraphitiFixture.list;
import static com.tekthar.graphiti.GraphitiFixture.mention;
import static com.tekthar.graphiti.GraphitiFixture.newGroup;
import static com.tekthar.graphiti.GraphitiFixture.save;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.SagaNode;
import com.tekthar.graphiti.search.SearchConfigRecipes;
import com.tekthar.graphiti.search.SearchDefaults;
import com.tekthar.graphiti.search.SearchResults;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GraphitiTest {
    private static List<String> uuids(List<? extends Object> records) {
        return records.stream().map(r -> r instanceof EntityEdge ? ((EntityEdge) r).getUuid()
                : r instanceof EntityNode ? ((EntityNode) r).getUuid() : ((EpisodicNode) r).getUuid())
                .collect(Collectors.toList());
    }

    // Construction

    @Test
    void builderExposesTheClients() {
        ScriptedLlmClient llm = new ScriptedLlmClient("{}");
        HashEmbedder embedder = new HashEmbedder();
        try (GraphitiFixture.Env env = create(llm, embedder, null, null)) {
            Graphiti graphiti = env.graphiti;
            assertSame(env.driver, graphiti.getDriver());
            assertSame(llm, graphiti.getLlmClient());
            assertSame(embedder, graphiti.getEmbedder());
            assertSame(llm.getTokenTracker(), graphiti.getTokenTracker());
            assertSame(env.driver, graphiti.getClients().getDriver());
            assertSame(embedder, graphiti.getClients().getEmbedder());
            assertTrue(graphiti.isStoreRawEpisodeContent());
            assertNull(graphiti.getMaxCoroutines());
            assertNotNull(graphiti.getNodes().getEntity());
            assertNotNull(graphiti.getEdges().getNextEpisode());
        }
    }

    @Test
    void createInMemoryUsesTheInMemoryDriver() {
        try (Graphiti graphiti = Graphiti.createInMemory(new ScriptedLlmClient("{}"), new HashEmbedder(),
                new LengthCrossEncoder())) {
            assertInstanceOf(InMemoryGraphDriver.class, graphiti.getDriver());
            await(graphiti.buildIndicesAndConstraints());
        }
    }

    @Test
    void driverIsRequired() {
        assertThrows(NullPointerException.class, () -> Graphiti.builder(null).llmClient(new ScriptedLlmClient("{}"))
                .embedder(new HashEmbedder()).crossEncoder(new LengthCrossEncoder()).build());
    }

    @Test
    void shortConstructorUsesTheDefaults() {
        // The OpenAI embedder and reranker need a key to be created.
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getenv("OPENAI_API_KEY") != null);
        ScriptedLlmClient llm = new ScriptedLlmClient("{}");
        try (Graphiti graphiti = new Graphiti(new InMemoryGraphDriver(), llm)) {
            assertSame(llm, graphiti.getLlmClient());
            assertInstanceOf(com.tekthar.graphiti.embedder.OpenAIEmbedder.class, graphiti.getEmbedder());
            assertInstanceOf(com.tekthar.graphiti.crossencoder.OpenAIRerankerClient.class, graphiti.getCrossEncoder());
            assertSame(InProcessGroupLock.SHARED, graphiti.getGroupLock());
        }
    }

    @Test
    void closeClosesTheDriver() {
        boolean[] closed = new boolean[1];
        InMemoryGraphDriver inner = new InMemoryGraphDriver();
        com.tekthar.graphiti.driver.GraphDriver driver = (com.tekthar.graphiti.driver.GraphDriver)
                java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                        new Class<?>[] {com.tekthar.graphiti.driver.GraphDriver.class}, (proxy, method, args) -> {
                            if (method.getName().equals("close")) {
                                closed[0] = true;
                                return null;
                            }
                            return method.invoke(inner, args);
                        });
        Graphiti graphiti = Graphiti.builder(driver).llmClient(new ScriptedLlmClient("{}"))
                .embedder(new HashEmbedder()).crossEncoder(new LengthCrossEncoder()).build();
        graphiti.close();
        assertTrue(closed[0]);
    }

    // Request scope (test_request_scope_concurrency.py). graphiti-java has no per-group database, so the shared driver
    // serves every group.

    @Test
    void requestScopeDefaultsToTheProvidersDefaultGroup() {
        try (GraphitiFixture.Env env = create()) {
            Graphiti.RequestScope scope = env.graphiti.resolveRequestScope(null);
            assertEquals("", scope.getGroupId());
            assertSame(env.driver, scope.getDriver());
            assertSame(env.graphiti.getClients(), scope.getClients());
            assertEquals("_", Graphiti.getDefaultGroupId("falkordb"));
            assertEquals("", Graphiti.getDefaultGroupId(InMemoryGraphDriver.PROVIDER_NAME));
        }
    }

    @Test
    void requestScopeKeepsTheSharedDriverForAnyGroup() {
        try (GraphitiFixture.Env env = create()) {
            List<CompletableFuture<Graphiti.RequestScope>> futures = IntStream.range(0, 8)
                    .mapToObj(i -> CompletableFuture.supplyAsync(() -> env.graphiti.resolveRequestScope("group-" + i)))
                    .collect(Collectors.toList());
            List<Graphiti.RequestScope> scopes = futures.stream().map(CompletableFuture::join)
                    .collect(Collectors.toList());
            for (Graphiti.RequestScope scope : scopes) {
                assertSame(env.driver, scope.getDriver());
            }
            assertEquals(IntStream.range(0, 8).mapToObj(i -> "group-" + i).collect(Collectors.toList()),
                    scopes.stream().map(Graphiti.RequestScope::getGroupId).collect(Collectors.toList()));
            assertThrows(GroupIdValidationException.class, () -> env.graphiti.resolveRequestScope("bad group!"));
        }
    }

    // Retrieval and search

    @Test
    void retrieveEpisodesReturnsTheLatestBeforeTheReferenceTime() {
        try (GraphitiFixture.Env env = create()) {
            String group = newGroup();
            EpisodicNode e1 = episode(group, "Test message 1", NOW.minusDays(2), "test_episode_1");
            EpisodicNode e2 = episode(group, "Test message 2", NOW.minusDays(4), "test_episode_2");
            EpisodicNode e3 = episode(group, "Test message 3", NOW.minusDays(6), "test_episode_3");
            env.driver.episodeNodeOps().saveBulk(list(e1, e2, e3));

            List<EpisodicNode> episodes = await(env.graphiti.retrieveEpisodes(RetrieveEpisodesRequest
                    .builder(NOW.minusDays(3)).lastN(5).groupIds(list(group)).source(EpisodeType.MESSAGE).build()));

            assertEquals(list("test_episode_3", "test_episode_2"),
                    episodes.stream().map(EpisodicNode::getName).collect(Collectors.toList()));
        }
    }

    @Test
    void searchReturnsFactsAndRespectsTheLimit() {
        try (GraphitiFixture.Env env = create()) {
            String group = newGroup();
            EntityNode alice = entity(group, "Alice");
            EntityNode bob = entity(group, "Bob");
            List<EntityEdge> facts = IntStream.range(0, 5)
                    .mapToObj(i -> fact(group, alice, bob, "Alice likes Bob number " + i))
                    .collect(Collectors.toList());
            save(env.driver, list(), list(), list(alice, bob), facts);

            List<EntityEdge> edges = await(env.graphiti.search("Alice likes Bob",
                    SearchOptions.builder().groupIds(list(group)).numResults(3).build()));
            assertEquals(3, edges.size());
            assertTrue(uuids(facts).containsAll(uuids(edges)));

            // The shared recipe is not changed by the limit (upstream mutates it).
            assertEquals(SearchDefaults.DEFAULT_SEARCH_LIMIT, SearchConfigRecipes.EDGE_HYBRID_SEARCH_RRF.getLimit());

            List<EntityEdge> centred = await(env.graphiti.search("Alice likes Bob",
                    SearchOptions.builder().centerNodeUuid(alice.getUuid()).groupIds(list(group)).build()));
            assertEquals(5, centred.size());
        }
    }

    @Test
    void advancedSearchReturnsEveryScope() {
        try (GraphitiFixture.Env env = create()) {
            String group = newGroup();
            EntityNode alice = entity(group, "Alice", "Alice is an engineer");
            EntityNode bob = entity(group, "Bob");
            save(env.driver, list(), list(), list(alice, bob), list(fact(group, alice, bob, "Alice manages Bob")));

            SearchResults results = await(env.graphiti.search("Alice", SearchConfigRecipes.COMBINED_HYBRID_SEARCH_RRF,
                    AdvancedSearchOptions.builder().groupIds(list(group)).build()));
            assertFalse(results.getEdges().isEmpty());
            assertTrue(uuids(results.getNodes()).contains(alice.getUuid()));

            SearchResults advanced = await(env.graphiti.searchAdvanced("Alice", null,
                    AdvancedSearchOptions.builder().groupIds(list(group)).build()));
            assertFalse(advanced.getNodes().isEmpty());
        }
    }

    @Test
    void getNodesAndEdgesByEpisode() {
        try (GraphitiFixture.Env env = create()) {
            String group = newGroup();
            EpisodicNode episode = episode(group, "Alice likes Bob", NOW);
            EntityNode alice = entity(group, "Alice");
            EntityNode bob = entity(group, "Bob");
            EntityEdge edge = fact(group, alice, bob, "Alice likes Bob", episode);
            episode.setEntityEdges(list(edge.getUuid()));
            save(env.driver, list(episode), list(mention(episode, alice), mention(episode, bob)), list(alice, bob),
                    list(edge));

            SearchResults results = await(env.graphiti.getNodesAndEdgesByEpisode(list(episode.getUuid())));

            assertEquals(list(edge.getUuid()), uuids(results.getEdges()));
            assertEquals(new HashSet<>(list(alice.getUuid(), bob.getUuid())), new HashSet<>(uuids(results.getNodes())));
        }
    }

    // Namespaces

    @Test
    void namespacesEmbedOnSaveAndReadBack() {
        HashEmbedder embedder = new HashEmbedder();
        try (GraphitiFixture.Env env = create(null, embedder, null, null)) {
            Graphiti graphiti = env.graphiti;
            String group = newGroup();
            EntityNode alice = entity(group, "Alice");
            EntityNode bob = entity(group, "Bob");

            await(graphiti.getNodes().getEntity().save(alice));
            await(graphiti.getNodes().getEntity().save(bob));
            assertNotNull(alice.getNameEmbedding());
            EntityEdge edge = await(graphiti.getEdges().getEntity().save(fact(group, alice, bob, "Alice likes Bob")));
            assertNotNull(edge.getFactEmbedding());
            assertEquals(3, embedder.calls());

            EntityNode loaded = await(graphiti.getNodes().getEntity().getByUuid(alice.getUuid()));
            assertNull(loaded.getNameEmbedding());
            await(graphiti.getNodes().getEntity().loadEmbeddings(loaded));
            assertArrayEquals(alice.getNameEmbedding(), loaded.getNameEmbedding());
            assertEquals(list(edge.getUuid()),
                    uuids(await(graphiti.getEdges().getEntity().getBetweenNodes(alice.getUuid(), bob.getUuid()))));

            await(graphiti.getNodes().getEntity().deleteByGroupId(group));
            assertTrue(await(graphiti.getNodes().getEntity().getByGroupIds(list(group))).isEmpty());
            assertTrue(await(graphiti.getEdges().getEntity().getByGroupIds(list(group))).isEmpty());
            failure(NodeNotFoundException.class, graphiti.getNodes().getSaga().getByUuid("missing"));
        }
    }

    // Communities

    @Test
    void buildCommunitiesSavesNamedAndEmbeddedCommunities() {
        ScriptedLlmClient llm = new ScriptedLlmClient(call -> call.text().contains("one sentence description")
                ? "{\"description\": \"Alice and Bob\"}"
                : "{\"summary\": \"Alice and Bob work together.\"}");
        try (GraphitiFixture.Env env = create(llm)) {
            String group = newGroup();
            EntityNode alice = entity(group, "Alice", "Alice summary");
            EntityNode bob = entity(group, "Bob", "Bob summary");
            save(env.driver, list(), list(), list(alice, bob), list(fact(group, alice, bob, "Alice works with Bob")));

            BuildCommunitiesResults built = await(env.graphiti.buildCommunities(list(group)));

            assertEquals(1, built.getCommunities().size());
            CommunityNode community = built.getCommunities().get(0);
            assertEquals("Alice and Bob", community.getName());
            assertEquals(2, built.getCommunityEdges().size());
            CommunityNode stored = env.driver.communityNodeOps().getByUuid(community.getUuid());
            env.driver.communityNodeOps().loadNameEmbedding(stored);
            assertNotNull(stored.getNameEmbedding());
            for (ScriptedLlmClient.Call call : llm.snapshot()) {
                assertEquals("build_communities", call.context.getOperation());
            }

            // Rebuilding replaces the group's communities.
            await(env.graphiti.buildCommunities(list(group)));
            assertEquals(1, env.driver.communityNodeOps().getByGroupIds(list(group)).size());
        }
    }

    // Removal (test_remove_episode, test_remove_episode_keeps_restated_fact)

    @Test
    void removeEpisodeDeletesWhatOnlyItProduced() {
        try (GraphitiFixture.Env env = create()) {
            String group = newGroup();
            EpisodicNode episode = episode(group, "Alice likes Bob", NOW);
            EntityNode alice = entity(group, "Alice", "Alice summary");
            EntityNode bob = entity(group, "Bob", "Bob summary");
            EntityEdge edge = fact(group, alice, bob, "Alice likes Bob", episode);
            episode.setEntityEdges(list(edge.getUuid()));
            List<EpisodicEdge> mentions = list(mention(episode, alice), mention(episode, bob));
            save(env.driver, list(episode), mentions, list(alice, bob), list(edge));

            await(env.graphiti.removeEpisode(episode.getUuid()));

            assertTrue(env.driver.episodeNodeOps().getByUuids(list(episode.getUuid())).isEmpty());
            assertTrue(env.driver.entityNodeOps().getByUuids(list(alice.getUuid(), bob.getUuid())).isEmpty());
            assertTrue(env.driver.entityEdgeOps().getByUuids(list(edge.getUuid())).isEmpty());
            assertTrue(env.driver.episodicEdgeOps().getByUuids(
                    mentions.stream().map(EpisodicEdge::getUuid).collect(Collectors.toList())).isEmpty());

            // Adding the same records again works.
            save(env.driver, list(episode), mentions, list(alice, bob), list(edge));
            assertEquals(2, env.driver.entityNodeOps().getByUuids(list(alice.getUuid(), bob.getUuid())).size());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void removeEpisodeKeepsARestatedFact(boolean removeFirstEpisodeFirst) {
        try (GraphitiFixture.Env env = create(new ScriptedLlmClient("{\"summaries\": [{\"name\": \"Alice\", "
                + "\"summary\": \"Alice summary\"}, {\"name\": \"Bob\", \"summary\": \"Bob summary\"}]}"))) {
            String group = newGroup();
            EpisodicNode episode1 = episode(group, "Alice likes Bob", NOW, "episode1");
            EpisodicNode episode2 = episode(group, "Alice likes Bob", NOW, "episode2");
            EntityNode alice = entity(group, "Alice", "Alice summary");
            EntityNode bob = entity(group, "Bob", "Bob summary");
            EntityEdge edge = fact(group, alice, bob, "Alice likes Bob", episode1, episode2);
            float[] factEmbedding = HashEmbedder.vector(edge.getFact());
            edge.setFactEmbedding(factEmbedding);
            episode1.setEntityEdges(list(edge.getUuid()));
            episode2.setEntityEdges(list(edge.getUuid()));
            save(env.driver, list(episode1, episode2), list(mention(episode1, alice), mention(episode1, bob),
                    mention(episode2, alice), mention(episode2, bob)), list(alice, bob), list(edge));

            EpisodicNode first = removeFirstEpisodeFirst ? episode1 : episode2;
            EpisodicNode second = removeFirstEpisodeFirst ? episode2 : episode1;

            await(env.graphiti.removeEpisode(first.getUuid()));

            EntityEdge surviving = env.driver.entityEdgeOps().getByUuid(edge.getUuid());
            env.driver.entityEdgeOps().loadEmbeddings(surviving);
            assertEquals(list(second.getUuid()), surviving.getEpisodes());
            assertArrayEquals(factEmbedding, surviving.getFactEmbedding());
            assertTrue(env.driver.episodeNodeOps().getByUuids(list(first.getUuid())).isEmpty());
            assertEquals(2, env.driver.entityNodeOps().getByUuids(list(alice.getUuid(), bob.getUuid())).size());

            await(env.graphiti.removeEpisode(second.getUuid()));

            assertTrue(env.driver.entityEdgeOps().getByUuids(list(edge.getUuid())).isEmpty());
            assertTrue(env.driver.entityNodeOps().getByUuids(list(alice.getUuid(), bob.getUuid())).isEmpty());
        }
    }

    @Test
    void removeEpisodeKeepsTheStoredSummaryWhenTheRebuildFails() {
        // The rebuild throws, which must leave the stored summary, as upstream's
        // test_remove_episode_keeps_old_summary_when_rebuild_fails.
        ScriptedLlmClient llm = new ScriptedLlmClient(call -> {
            throw new IllegalStateException("summary failure");
        });
        try (GraphitiFixture.Env env = create(llm)) {
            String group = newGroup();
            EpisodicNode removed = episode(group, "Alice mentioned OLD_MARKER and spoke with Bob.", NOW.minusDays(3));
            EpisodicNode remaining = episode(group, "Alice started the first remaining project.", NOW.minusDays(2));
            EntityNode alice = entity(group, "Alice", "Alice has marker OLD_MARKER");
            EntityNode bob = entity(group, "Bob", "Bob summary");
            EntityEdge edge = fact(group, alice, bob, "Alice has marker OLD_MARKER", removed);
            removed.setEntityEdges(list(edge.getUuid()));
            save(env.driver, list(removed, remaining),
                    list(mention(removed, alice), mention(removed, bob), mention(remaining, alice)), list(alice, bob),
                    list(edge));

            await(env.graphiti.removeEpisode(removed.getUuid()));

            assertTrue(env.driver.entityNodeOps().getByUuids(list(bob.getUuid())).isEmpty());
            assertTrue(env.driver.entityEdgeOps().getByUuids(list(edge.getUuid())).isEmpty());
            assertEquals("Alice has marker OLD_MARKER", env.driver.entityNodeOps().getByUuid(alice.getUuid())
                    .getSummary());
        }
    }

    @Test
    void removeEpisodeRebuildsTheSummaryFromTheRemainingEpisodes() {
        ScriptedLlmClient llm = new ScriptedLlmClient(
                "{\"summaries\": [{\"name\": \"Alice\", \"summary\": \"Alice works on the pilot project.\"}]}");
        try (GraphitiFixture.Env env = create(llm)) {
            String group = newGroup();
            EpisodicNode episode1 = episode(group, "Alice mentioned OLD_MARKER and spoke with Bob.", NOW.minusDays(1));
            EpisodicNode episode2 = episode(group, "Alice works on the pilot project with Carol.", NOW);
            EntityNode alice = entity(group, "Alice", "Alice has marker OLD_MARKER\nAlice works on the pilot project.");
            EntityNode bob = entity(group, "Bob", "Bob summary");
            EntityNode carol = entity(group, "Carol", "Carol summary");
            EntityEdge edge1 = fact(group, alice, bob, "Alice has marker OLD_MARKER", episode1);
            EntityEdge edge2 = fact(group, alice, carol, "Alice works on the pilot project", episode2);
            episode1.setEntityEdges(list(edge1.getUuid()));
            episode2.setEntityEdges(list(edge2.getUuid()));
            save(env.driver, list(episode1, episode2), list(mention(episode1, alice), mention(episode1, bob),
                    mention(episode2, alice), mention(episode2, carol)), list(alice, bob, carol), list(edge1, edge2));

            await(env.graphiti.removeEpisode(episode1.getUuid()));

            List<ScriptedLlmClient.Call> calls = llm.snapshot();
            assertEquals(1, calls.size());
            assertTrue(calls.get(0).text().contains(episode2.getContent()));
            assertFalse(calls.get(0).text().contains("OLD_MARKER"));
            assertEquals("Alice works on the pilot project.",
                    env.driver.entityNodeOps().getByUuid(alice.getUuid()).getSummary());
            assertTrue(env.driver.entityNodeOps().getByUuids(list(bob.getUuid())).isEmpty());
            assertEquals(1, env.driver.entityNodeOps().getByUuids(list(carol.getUuid())).size());
            assertEquals(1, env.driver.entityEdgeOps().getByUuids(list(edge2.getUuid())).size());
        }
    }

    @Test
    void removeEpisodeRebuildsTheSummaryInBatches() {
        Deque<String> responses = new ArrayDeque<>(Arrays.asList(
                "{\"summaries\": [{\"name\": \"Alice\", \"summary\": \"summary-1\"}]}",
                "{\"summaries\": [{\"name\": \"Alice\", \"summary\": \"summary-2\"}]}"));
        ScriptedLlmClient llm = new ScriptedLlmClient(call -> responses.removeFirst());
        try (GraphitiFixture.Env env = create(llm)) {
            env.graphiti.setSummaryRebuildBatch(2);
            String group = newGroup();
            EpisodicNode removed = episode(group, "Alice mentioned OLD_MARKER and spoke with Bob.", NOW.minusDays(4));
            EpisodicNode oldest = episode(group, "Alice started the first remaining project.", NOW.minusDays(3));
            EpisodicNode middle = episode(group, "Alice continued the second remaining project.", NOW.minusDays(2));
            EpisodicNode newest = episode(group, "Alice completed the newest remaining project.", NOW.minusDays(1));
            EntityNode alice = entity(group, "Alice", "Alice original summary");
            EntityNode bob = entity(group, "Bob", "Bob summary");
            EntityEdge edge = fact(group, alice, bob, "Alice has marker OLD_MARKER", removed);
            removed.setEntityEdges(list(edge.getUuid()));
            save(env.driver, list(removed, oldest, middle, newest),
                    list(mention(removed, alice), mention(removed, bob), mention(oldest, alice),
                            mention(middle, alice), mention(newest, alice)),
                    list(alice, bob), list(edge));

            await(env.graphiti.removeEpisode(removed.getUuid()));

            assertEquals("summary-2", env.driver.entityNodeOps().getByUuid(alice.getUuid()).getSummary());
            List<ScriptedLlmClient.Call> calls = llm.snapshot();
            assertEquals(2, calls.size());
            assertTrue(calls.get(0).text().contains(oldest.getContent()));
            assertTrue(calls.get(0).text().contains(middle.getContent()));
            assertFalse(calls.get(0).text().contains(newest.getContent()));
            assertTrue(calls.get(1).text().contains(newest.getContent()));
            assertTrue(calls.get(1).text().contains("summary-1"));
        }
    }

    // Strict removal and group deletion (graphiti-net additions)

    @Test
    void strictRemovalLeavesNoTextFromTheEpisode() {
        ScriptedLlmClient llm = new ScriptedLlmClient(
                "{\"summaries\": [{\"name\": \"Alice\", \"summary\": \"Alice works on the pilot project.\"}]}");
        try (GraphitiFixture.Env env = create(llm)) {
            InMemoryGraphDriver driver = env.driver;
            String group = newGroup();
            EpisodicNode removed = episode(group, "Alice mentioned OLD_MARKER and works with Bob.", NOW.minusDays(1));
            EpisodicNode kept = episode(group, "Alice works with Bob on the pilot project.", NOW);
            EntityNode alice = entity(group, "Alice", "Alice has marker OLD_MARKER and works on the pilot project.");
            alice.getAttributes().put("code_name", "OLD_MARKER");
            EntityNode bob = entity(group, "Bob", "Bob summary");
            // A merged fact both episodes state, whose text carries the removed episode's detail.
            EntityEdge merged = fact(group, alice, bob, "Alice works with Bob (OLD_MARKER)", removed, kept);
            removed.setEntityEdges(list(merged.getUuid()));
            kept.setEntityEdges(list(merged.getUuid()));
            save(driver, list(removed, kept), list(mention(removed, alice), mention(removed, bob),
                    mention(kept, alice), mention(kept, bob)), list(alice, bob), list(merged));
            CommunityNode community = new CommunityNode("c", group);
            community.setCreatedAt(NOW);
            community.setSummary("Alice has marker OLD_MARKER");
            driver.communityNodeOps().save(community);
            driver.communityEdgeOps().save(new CommunityEdge(group, community.getUuid(), alice.getUuid(), NOW));
            SagaNode saga = new SagaNode("chat", group);
            saga.setCreatedAt(NOW);
            saga.setSummary("OLD_MARKER was mentioned");
            saga.setFirstEpisodeUuid(removed.getUuid());
            saga.setLastEpisodeUuid(kept.getUuid());
            saga.setLastSummarizedAt(NOW);
            driver.sagaNodeOps().save(saga);
            driver.hasEpisodeEdgeOps().saveBulk(list(
                    new HasEpisodeEdge(group, saga.getUuid(), removed.getUuid(), NOW),
                    new HasEpisodeEdge(group, saga.getUuid(), kept.getUuid(), NOW)));

            await(env.graphiti.removeEpisode(removed.getUuid(), true));

            List<EntityEdge> facts = driver.entityEdgeOps().getByGroupIds(list(group));
            List<EntityNode> entities = driver.entityNodeOps().getByGroupIds(list(group));
            List<CommunityNode> communities = driver.communityNodeOps().getByGroupIds(list(group));
            List<SagaNode> sagas = driver.sagaNodeOps().getByGroupIds(list(group));
            assertTrue(facts.stream().noneMatch(f -> f.getFact().contains("OLD_MARKER")));
            assertTrue(entities.stream().noneMatch(e -> e.getSummary().contains("OLD_MARKER")));
            assertTrue(entities.stream().noneMatch(e -> e.getAttributes().containsValue("OLD_MARKER")));
            assertTrue(communities.isEmpty());
            assertEquals(1, sagas.size());
            SagaNode resetSaga = sagas.get(0);
            assertEquals("", resetSaga.getSummary());
            assertNull(resetSaga.getLastSummarizedAt());
            assertEquals(kept.getUuid(), resetSaga.getFirstEpisodeUuid());
            assertEquals(kept.getUuid(), resetSaga.getLastEpisodeUuid());

            // The other episode and the entities it mentions survive.
            assertEquals(1, driver.episodeNodeOps().getByUuids(list(kept.getUuid())).size());
            assertEquals(2, entities.size());
        }
    }

    @Test
    void defaultRemovalKeepsMergedFactsThatStrictRemovalDeletes() {
        try (GraphitiFixture.Env env = create()) {
            String group = newGroup();
            EpisodicNode removed = episode(group, "one", NOW);
            EpisodicNode kept = episode(group, "two", NOW);
            EntityNode alice = entity(group, "Alice");
            EntityNode bob = entity(group, "Bob");
            EntityEdge merged = fact(group, alice, bob, "Alice knows Bob", removed, kept);
            removed.setEntityEdges(list(merged.getUuid()));
            save(env.driver, list(removed, kept), list(mention(removed, alice), mention(removed, bob),
                    mention(kept, alice), mention(kept, bob)), list(alice, bob), list(merged));

            await(env.graphiti.removeEpisode(removed.getUuid()));

            assertEquals(list(kept.getUuid()), env.driver.entityEdgeOps().getByUuid(merged.getUuid()).getEpisodes());
        }
    }

    @Test
    void clearDataRemovesEverythingInTheGroupOnly() {
        try (GraphitiFixture.Env env = create()) {
            InMemoryGraphDriver driver = env.driver;
            String group = newGroup();
            String other = newGroup();
            for (String g : list(group, other)) {
                EpisodicNode episode = episode(g, "Alice likes Bob", NOW);
                EntityNode alice = entity(g, "Alice");
                EntityNode bob = entity(g, "Bob");
                save(driver, list(episode), list(mention(episode, alice), mention(episode, bob)), list(alice, bob),
                        list(fact(g, alice, bob, "Alice likes Bob", episode)));
                SagaNode saga = new SagaNode("chat", g);
                saga.setCreatedAt(NOW);
                driver.sagaNodeOps().save(saga);
                driver.hasEpisodeEdgeOps().save(new HasEpisodeEdge(g, saga.getUuid(), episode.getUuid(), NOW));
                CommunityNode community = new CommunityNode("c", g);
                community.setCreatedAt(NOW);
                driver.communityNodeOps().save(community);
                driver.communityEdgeOps().save(new CommunityEdge(g, community.getUuid(), alice.getUuid(), NOW));
            }

            await(env.graphiti.clearData(list(group)));

            List<String> groups = list(group);
            assertTrue(driver.episodeNodeOps().getByGroupIds(groups).isEmpty());
            assertTrue(driver.entityNodeOps().getByGroupIds(groups).isEmpty());
            assertTrue(driver.entityEdgeOps().getByGroupIds(groups).isEmpty());
            assertTrue(driver.episodicEdgeOps().getByGroupIds(groups).isEmpty());
            assertTrue(driver.sagaNodeOps().getByGroupIds(groups).isEmpty());
            assertTrue(driver.hasEpisodeEdgeOps().getByGroupIds(groups).isEmpty());
            assertTrue(driver.communityNodeOps().getByGroupIds(groups).isEmpty());
            assertTrue(driver.communityEdgeOps().getByGroupIds(groups).isEmpty());

            List<String> others = list(other);
            assertEquals(1, driver.episodeNodeOps().getByGroupIds(others).size());
            assertEquals(2, driver.entityNodeOps().getByGroupIds(others).size());
            assertEquals(1, driver.entityEdgeOps().getByGroupIds(others).size());
            assertEquals(1, driver.sagaNodeOps().getByGroupIds(others).size());
            assertEquals(1, driver.communityNodeOps().getByGroupIds(others).size());
        }
    }

    // add_episode: validation and the parts around extraction

    private static AddEpisodeRequest.Builder request(String body) {
        return AddEpisodeRequest.builder("n", body, "desc", NOW);
    }

    static final class ProtectedPerson {
        String summary;
    }

    @Test
    void addEpisodeValidatesItsArguments() {
        try (GraphitiFixture.Env env = create()) {
            Graphiti graphiti = env.graphiti;
            failure(GroupIdValidationException.class,
                    graphiti.addEpisode(request("body").groupId("bad group!").build()));
            IllegalArgumentException error = failure(IllegalArgumentException.class,
                    graphiti.addEpisode(request("body").excludedEntityTypes(list("Unknown")).build()));
            assertTrue(error.getMessage().startsWith(
                    "Invalid excluded entity types: ['Unknown']. Available types: ['Entity']"), error.getMessage());
            Map<String, Class<?>> types = new LinkedHashMap<>();
            types.put("Person", ProtectedPerson.class);
            failure(EntityTypeValidationException.class, graphiti.addEpisode(request("body").entityTypes(types)
                    .build()));
            failure(NodeNotFoundException.class, graphiti.addEpisode(request("body").uuid("missing").build()));
            failure(NullPointerException.class, graphiti.addEpisode(null));
        }
    }

    @Test
    void addEpisodeHonoursCancellation() {
        try (GraphitiFixture.Env env = create()) {
            CancellationToken token = new CancellationToken();
            token.cancel();
            CompletableFuture<AddEpisodeResults> future = env.graphiti.addEpisode(request("body").build(), token);
            failure(java.util.concurrent.CancellationException.class, future);
            assertTrue(future.isCancelled());
        }
    }

    @Test
    void withAGateTheEpisodeIsSavedBeforeAnyModelCall() {
        ModelCallGate gate = (call, token) -> false;
        try (GraphitiFixture.Env env = create(null, null, null, gate)) {
            String group = newGroup();
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("class", "restricted");

            // The call fails with ModelCallRefusedException, and the episode stays saved, unprocessed, ready to be
            // processed later by uuid.
            ModelCallRefusedException refused = failure(ModelCallRefusedException.class, env.graphiti.addEpisode(
                    AddEpisodeRequest.builder("n", "Alice likes Bob", "desc", NOW).groupId(group)
                            .episodeMetadata(metadata).build()));

            List<EpisodicNode> episodes = env.driver.episodeNodeOps().getByGroupIds(list(group));
            assertEquals(1, episodes.size());
            EpisodicNode episode = episodes.get(0);
            assertEquals("Alice likes Bob", episode.getContent());
            assertEquals("restricted", episode.getEpisodeMetadata().get("class"));
            assertTrue(episode.getEntityEdges().isEmpty());
            assertEquals(episode.getUuid(), refused.getEpisodeUuid());
            assertEquals("restricted", refused.getCall().getEpisodeMetadata().get("class"));
        }
    }

    @Test
    void withoutAGateNothingIsSavedWhenProcessingFails() {
        ScriptedLlmClient llm = new ScriptedLlmClient(call -> {
            throw new IllegalStateException("extraction failure");
        });
        try (GraphitiFixture.Env env = create(llm)) {
            String group = newGroup();
            failure(IllegalStateException.class,
                    env.graphiti.addEpisode(request("Alice likes Bob").groupId(group).build()));
            assertTrue(env.driver.episodeNodeOps().getByGroupIds(list(group)).isEmpty());
        }
    }

    @Test
    void refusedEpisodeCanBeReprocessedByUuid() {
        boolean[] allow = {false};
        ModelCallGate gate = (call, token) -> allow[0];
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"extracted_entities\": [], \"edges\": []}");
        try (GraphitiFixture.Env env = create(llm, null, null, gate)) {
            String group = newGroup();
            ModelCallRefusedException refused = failure(ModelCallRefusedException.class,
                    env.graphiti.addEpisode(request("Alice likes Bob").groupId(group).build()));

            allow[0] = true;
            AddEpisodeResults results = await(env.graphiti.addEpisode(
                    AddEpisodeRequest.builder("ignored", "ignored", "ignored", NOW).uuid(refused.getEpisodeUuid())
                            .build()));

            assertEquals(refused.getEpisodeUuid(), results.getEpisode().getUuid());
            assertEquals("Alice likes Bob", results.getEpisode().getContent());
            assertEquals(1, env.driver.episodeNodeOps().getByGroupIds(list(group)).size());
            assertTrue(llm.snapshot().stream().allMatch(c -> c.text().contains("Alice likes Bob")));
        }
    }

    // add_triplet: signature-level parts (test_add_triplet.py needs resolve_extracted_edge)

    @Test
    void addTripletEmbedsMissingEmbeddingsFirst() {
        HashEmbedder embedder = new HashEmbedder();
        try (GraphitiFixture.Env env = create(null, embedder, null, null)) {
            String group = newGroup();
            EntityNode alice = entity(group, "Alice");
            EntityNode bob = entity(group, "Bob");
            save(env.driver, list(), list(), list(alice, bob), list());
            EntityEdge edge = fact(group, alice, bob, "Alice manages Bob");

            AddTripletResults result = await(env.graphiti.addTriplet(alice, edge, bob));
            assertNotNull(edge.getFactEmbedding());
            assertTrue(result.getEdges().stream().anyMatch(e -> e.getFact().equals("Alice manages Bob")));
            assertEquals(alice.getUuid(), edge.getSourceNodeUuid());
            assertEquals(bob.getUuid(), edge.getTargetNodeUuid());
        }
    }

    @Test
    void storeRawEpisodeContentFalseEmptiesTheStoredEpisode() {
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"extracted_entities\": [], \"edges\": []}");
        try (GraphitiFixture.Env env = create(GraphitiFixture.builder(llm, null, null, null)
                .storeRawEpisodeContent(false))) {
            String group = newGroup();
            AddEpisodeResults results = await(env.graphiti.addEpisode(request("Alice likes Bob").groupId(group)
                    .build()));
            assertEquals("", env.driver.episodeNodeOps().getByUuid(results.getEpisode().getUuid()).getContent());
            assertEquals(Collections.emptyList(), results.getNodes());
        }
    }

    @Test
    void addEpisodeWithASagaChainsEpisodes() {
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"extracted_entities\": [], \"edges\": []}");
        try (GraphitiFixture.Env env = create(llm)) {
            String group = newGroup();
            AddEpisodeResults first = await(env.graphiti.addEpisode(
                    AddEpisodeRequest.builder("one", "first", "chat", NOW).groupId(group).saga("support").build()));
            AddEpisodeResults second = await(env.graphiti.addEpisode(
                    AddEpisodeRequest.builder("two", "second", "chat", NOW.plusMinutes(1)).groupId(group)
                            .saga("support").sagaPreviousEpisodeUuid(first.getEpisode().getUuid()).build()));

            SagaNode saga = env.driver.sagaNodeOps().getByName("support", group);
            assertNotNull(saga);
            assertEquals(NOW, saga.getCreatedAt());
            assertEquals(first.getEpisode().getUuid(), saga.getFirstEpisodeUuid());
            assertEquals(second.getEpisode().getUuid(), saga.getLastEpisodeUuid());
            assertEquals(1, env.driver.nextEpisodeEdgeOps().getByGroupIds(list(group)).size());
            assertEquals(2, env.driver.hasEpisodeEdgeOps().getByGroupIds(list(group)).size());
            Set<String> sagaEpisodes = env.driver.episodeNodeOps().getBySaga(saga.getUuid(), null).stream()
                    .map(EpisodicNode::getUuid).collect(Collectors.toSet());
            assertEquals(new HashSet<>(list(first.getEpisode().getUuid(), second.getEpisode().getUuid())),
                    sagaEpisodes);
        }
    }
}
