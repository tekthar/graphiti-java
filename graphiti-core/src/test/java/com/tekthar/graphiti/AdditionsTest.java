// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Graphiti/AdditionsTests.cs: graphiti-net additions (the
// group lock, the call context, per-call token usage and the model call gate).

package com.tekthar.graphiti;

import static com.tekthar.graphiti.GraphitiFixture.NOW;
import static com.tekthar.graphiti.GraphitiFixture.await;
import static com.tekthar.graphiti.GraphitiFixture.create;
import static com.tekthar.graphiti.GraphitiFixture.entity;
import static com.tekthar.graphiti.GraphitiFixture.episode;
import static com.tekthar.graphiti.GraphitiFixture.fact;
import static com.tekthar.graphiti.GraphitiFixture.failure;
import static com.tekthar.graphiti.GraphitiFixture.list;
import static com.tekthar.graphiti.GraphitiFixture.newGroup;
import static com.tekthar.graphiti.GraphitiFixture.pause;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.TokenUsage;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.SagaNode;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.search.SearchConfigRecipes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class AdditionsTest {
    // Concurrent triplets can see each other's fact as an invalidation candidate, which asks the LLM.
    private static final String DEDUPE_ANSWER = "{\"duplicate_facts\": [], \"contradicted_facts\": []}";

    /** An embedder whose calls wait for {@link #release()}, counting how many run at once. */
    private static final class BlockingEmbedder extends EmbedderClient {
        final CountDownLatch release = new CountDownLatch(1);
        final CountDownLatch firstEntered = new CountDownLatch(1);
        final CountDownLatch secondEntered = new CountDownLatch(1);
        final AtomicInteger entries = new AtomicInteger();
        final AtomicInteger running = new AtomicInteger();
        final AtomicInteger maxConcurrent = new AtomicInteger();

        void release() {
            release.countDown();
        }

        @Override
        public float[] create(String inputData, CancellationToken cancellationToken) {
            int entry = entries.incrementAndGet();
            int now = running.incrementAndGet();
            maxConcurrent.accumulateAndGet(now, Math::max);
            (entry == 1 ? firstEntered : secondEntered).countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Not released");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException();
            } finally {
                running.decrementAndGet();
            }
            return HashEmbedder.vector(inputData);
        }
    }

    private static final class Triplet {
        final EntityNode source;
        final EntityEdge edge;
        final EntityNode target;

        Triplet(String group) {
            source = entity(group, "Alice");
            target = entity(group, "Bob");
            edge = fact(group, source, target, "Alice manages Bob");
        }
    }

    private static void awaitLatch(CountDownLatch latch) throws InterruptedException {
        assertTrue(latch.await(10, TimeUnit.SECONDS), "timed out");
    }

    private static SagaNode sagaWithOneEpisode(InMemoryGraphDriver driver, String group) {
        SagaNode saga = new SagaNode("chat", group);
        saga.setCreatedAt(NOW);
        driver.sagaNodeOps().save(saga);
        EpisodicNode episode = episode(group, "hello", NOW);
        driver.episodeNodeOps().save(episode);
        driver.hasEpisodeEdgeOps().save(new HasEpisodeEdge(group, saga.getUuid(), episode.getUuid(), NOW));
        return saga;
    }

    // Group lock

    @Test
    void inProcessLockSerialisesOneGroupAndNotOthers() {
        InProcessGroupLock groupLock = new InProcessGroupLock();
        GroupLock.Handle held = groupLock.acquire("a", CancellationToken.NONE);

        CompletableFuture<GroupLock.Handle> sameGroup =
                CompletableFuture.supplyAsync(() -> groupLock.acquire("a", CancellationToken.NONE));
        GroupLock.Handle otherGroup =
                await(CompletableFuture.supplyAsync(() -> groupLock.acquire("b", CancellationToken.NONE)));
        pause();
        assertFalse(sameGroup.isDone());

        held.close();
        GroupLock.Handle second = await(sameGroup);
        second.close();
        otherGroup.close();
        // Closing twice is harmless, and released groups are forgotten.
        second.close();
        assertEquals(0, groupLock.activeGroups());
    }

    @Test
    void cancelledWaitDoesNotTakeTheLock() {
        InProcessGroupLock groupLock = new InProcessGroupLock();
        GroupLock.Handle held = groupLock.acquire("a", CancellationToken.NONE);
        CancellationToken cancellation = new CancellationToken();
        CompletableFuture<GroupLock.Handle> waiting =
                CompletableFuture.supplyAsync(() -> groupLock.acquire("a", cancellation));
        pause();
        cancellation.cancel();
        failure(CancellationException.class, waiting);

        held.close();
        await(CompletableFuture.supplyAsync(() -> groupLock.acquire("a", CancellationToken.NONE))).close();
        assertEquals(0, groupLock.activeGroups());
    }

    @Test
    void addEpisodeWaitsForTheGroupsLock() {
        ModelCallGate gate = (call, token) -> true;
        try (GraphitiFixture.Env env = create(null, null, null, gate)) {
            String group = newGroup();

            GroupLock.Handle held = env.graphiti.getGroupLock().acquire(group, CancellationToken.NONE);
            CompletableFuture<AddEpisodeResults> adding = env.graphiti.addEpisode(
                    AddEpisodeRequest.builder("n", "Alice likes Bob", "desc", NOW).groupId(group).build());
            pause();

            // With a gate the episode is saved first thing inside the lock, so nothing saved means it is still waiting.
            assertFalse(adding.isDone());
            assertTrue(env.driver.episodeNodeOps().getByGroupIds(list(group)).isEmpty());

            held.close();
            adding.handle((r, e) -> null).join();
            assertEquals(1, env.driver.episodeNodeOps().getByGroupIds(list(group)).size());
        }
    }

    @Test
    void twoWritesToOneGroupRunOneAfterTheOther() throws InterruptedException {
        BlockingEmbedder embedder = new BlockingEmbedder();
        try (Graphiti graphiti = Graphiti.builder(new InMemoryGraphDriver()).llmClient(new ScriptedLlmClient("{}"))
                .embedder(embedder).crossEncoder(new LengthCrossEncoder()).groupLock(new InProcessGroupLock())
                .build()) {
            String group = newGroup();
            Triplet t1 = new Triplet(group);
            Triplet t2 = new Triplet(group);
            CompletableFuture<AddTripletResults> first = graphiti.addTriplet(t1.source, t1.edge, t1.target);
            awaitLatch(embedder.firstEntered);
            CompletableFuture<AddTripletResults> second = graphiti.addTriplet(t2.source, t2.edge, t2.target);
            pause();
            assertEquals(1, embedder.secondEntered.getCount());

            embedder.release();
            await(first);
            await(second);
            assertEquals(1, embedder.maxConcurrent.get());
        }
    }

    @Test
    void withoutTheLockWritesToOneGroupOverlap() throws InterruptedException {
        BlockingEmbedder embedder = new BlockingEmbedder();
        try (Graphiti graphiti = Graphiti.builder(new InMemoryGraphDriver())
                .llmClient(new ScriptedLlmClient(DEDUPE_ANSWER)).embedder(embedder)
                .crossEncoder(new LengthCrossEncoder()).groupLock(NoGroupLock.INSTANCE).build()) {
            String group = newGroup();
            Triplet t1 = new Triplet(group);
            Triplet t2 = new Triplet(group);
            CompletableFuture<AddTripletResults> first = graphiti.addTriplet(t1.source, t1.edge, t1.target);
            awaitLatch(embedder.firstEntered);
            CompletableFuture<AddTripletResults> second = graphiti.addTriplet(t2.source, t2.edge, t2.target);
            awaitLatch(embedder.secondEntered);

            embedder.release();
            await(first);
            await(second);
            assertEquals(2, embedder.maxConcurrent.get());
        }
    }

    // Call context

    @Test
    void llmCallsSeeTheOperationGroupAndPrompt() {
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"summary\": \"s\"}");
        try (GraphitiFixture.Env env = create(llm)) {
            String group = newGroup();
            SagaNode saga = sagaWithOneEpisode(env.driver, group);

            await(env.graphiti.summarizeSaga(saga.getUuid()));

            List<ScriptedLlmClient.Call> calls = llm.snapshot();
            assertEquals(1, calls.size());
            GraphitiCallContext context = calls.get(0).context;
            assertEquals("summarize_saga", context.getOperation());
            assertEquals(group, context.getGroupId());
            assertEquals(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA, context.getPromptName());
            assertNull(GraphitiCallContext.current());
        }
    }

    @Test
    void embeddingCallsSeeTheSearchContext() {
        HashEmbedder embedder = new HashEmbedder();
        try (GraphitiFixture.Env env = create(null, embedder, null, null)) {
            String group = newGroup();

            await(env.graphiti.search("Alice", SearchOptions.builder().groupIds(list(group)).build()));

            List<GraphitiCallContext> contexts = embedder.contexts();
            assertEquals(1, contexts.size());
            assertEquals("search", contexts.get(0).getOperation());
            assertEquals(group, contexts.get(0).getGroupId());
            assertNull(contexts.get(0).getPromptName());
        }
    }

    @Test
    @SuppressWarnings("try") // The scope is held for the calls, not referenced.
    void tokenUsageIsMeasuredPerOperation() {
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"summary\": \"s\"}").tokens(7, 3);
        GraphitiClients clients = GraphitiClients.builder().driver(new InMemoryGraphDriver()).llmClient(llm)
                .embedder(new HashEmbedder()).build();
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("summary", "x");

        List<CompletableFuture<GraphitiCallContext>> runs = new ArrayList<>();
        for (int calls : new int[] {2, 3}) {
            runs.add(CompletableFuture.supplyAsync(() -> {
                GraphitiCallContext callContext = GraphitiCallContext.builder("test").build();
                try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(callContext)) {
                    for (int i = 0; i < calls; i++) {
                        clients.completePrompt(PromptNames.SUMMARIZE_NODES_SUMMARY_DESCRIPTION, context,
                                CancellationToken.NONE);
                    }
                }
                return callContext;
            }));
        }

        GraphitiCallContext first = await(runs.get(0));
        GraphitiCallContext second = await(runs.get(1));
        assertEquals(new TokenUsage(14, 6), first.getUsage().getTotalUsage());
        assertEquals(new TokenUsage(21, 9), second.getUsage().getTotalUsage());
        assertEquals(3, second.getUsage().getUsage().get(PromptNames.SUMMARIZE_NODES_SUMMARY_DESCRIPTION)
                .getCallCount());
        assertEquals(new TokenUsage(35, 15), llm.getTokenTracker().getTotalUsage());
        for (ScriptedLlmClient.Call call : llm.snapshot()) {
            assertEquals(PromptNames.SUMMARIZE_NODES_SUMMARY_DESCRIPTION, call.promptName());
        }
    }

    // Model call gate

    @Test
    void aRefusedLlmCallThrowsAndIsNotMade() {
        List<ModelCallInfo> seen = Collections.synchronizedList(new ArrayList<>());
        ModelCallGate gate = (call, token) -> {
            seen.add(call);
            return false;
        };
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"summary\": \"s\"}");
        try (GraphitiFixture.Env env = create(llm, null, null, gate)) {
            String group = newGroup();
            SagaNode saga = sagaWithOneEpisode(env.driver, group);

            ModelCallRefusedException error =
                    failure(ModelCallRefusedException.class, env.graphiti.summarizeSaga(saga.getUuid()));

            assertTrue(llm.snapshot().isEmpty());
            assertEquals(ModelCallKind.LLM, error.getCall().getKind());
            assertEquals(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA, error.getCall().getPromptName());
            assertEquals("summarize_saga", error.getCall().getOperation());
            assertEquals(group, error.getCall().getGroupId());
            assertEquals(1, seen.size());
        }
    }

    @Test
    void aRefusedEmbeddingCallThrows() {
        HashEmbedder embedder = new HashEmbedder();
        ModelCallGate gate = (call, token) -> call.getKind() != ModelCallKind.EMBEDDING;
        try (GraphitiFixture.Env env = create(null, embedder, null, gate)) {
            ModelCallRefusedException error =
                    failure(ModelCallRefusedException.class, env.graphiti.search("Alice"));

            assertEquals(ModelCallKind.EMBEDDING, error.getCall().getKind());
            assertEquals("search", error.getCall().getOperation());
            assertEquals(0, embedder.calls());
            assertSame(embedder, env.graphiti.getEmbedder());
            assertNotSame(embedder, env.graphiti.getClients().getEmbedder());
        }
    }

    @Test
    void anAllowingGateSeesEveryCall() {
        List<ModelCallInfo> seen = Collections.synchronizedList(new ArrayList<>());
        ModelCallGate gate = (call, token) -> {
            seen.add(call);
            return true;
        };
        HashEmbedder embedder = new HashEmbedder();
        try (GraphitiFixture.Env env = create(null, embedder, null, gate)) {
            await(env.graphiti.search("Alice", SearchConfigRecipes.NODE_HYBRID_SEARCH_CROSS_ENCODER));

            assertEquals(1, embedder.calls());
            assertTrue(seen.stream().anyMatch(call -> call.getKind() == ModelCallKind.EMBEDDING));
        }
    }

    // Group isolation when reprocessing a stored episode

    @Test
    void reprocessingByUuidWithoutAGroupWorksInTheEpisodesGroup() {
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"extracted_entities\": [], \"edges\": []}");
        InProcessGroupLock groupLock = new InProcessGroupLock();
        try (GraphitiFixture.Env env = create(llm, null, groupLock, null)) {
            String group = newGroup();
            EpisodicNode stored = episode(group, "Alice likes Bob", NOW);
            env.driver.episodeNodeOps().save(stored);
            env.driver.episodeNodeOps().save(episode("", "SECRET of the default group", NOW.minusMinutes(1)));

            GroupLock.Handle held = groupLock.acquire(group, CancellationToken.NONE);
            CompletableFuture<AddEpisodeResults> adding = env.graphiti.addEpisode(
                    AddEpisodeRequest.builder("ignored", "ignored", "ignored", NOW).uuid(stored.getUuid()).build());
            pause();
            assertFalse(adding.isDone());
            held.close();
            AddEpisodeResults result = await(adding);

            assertEquals(group, result.getEpisode().getGroupId());
            List<ScriptedLlmClient.Call> calls = llm.snapshot();
            assertFalse(calls.isEmpty());
            for (ScriptedLlmClient.Call call : calls) {
                assertFalse(call.text().contains("SECRET"));
                assertEquals(group, call.context.getGroupId());
            }
        }
    }

    @Test
    void reprocessingByUuidInAnotherGroupIsRefused() {
        ScriptedLlmClient llm = new ScriptedLlmClient("{}");
        try (GraphitiFixture.Env env = create(llm)) {
            EpisodicNode stored = episode(newGroup(), "Alice likes Bob", NOW);
            env.driver.episodeNodeOps().save(stored);

            failure(IllegalArgumentException.class, env.graphiti.addEpisode(AddEpisodeRequest
                    .builder("n", "b", "d", NOW).groupId(newGroup()).uuid(stored.getUuid()).build()));
            failure(IllegalArgumentException.class, env.graphiti.addEpisodeBulk(AddEpisodeBulkRequest
                    .builder(list(RawEpisode.builder("n", "b", "d", EpisodeType.TEXT, NOW).uuid(stored.getUuid())
                            .build()))
                    .groupId(newGroup()).build()));
            assertTrue(llm.snapshot().isEmpty());
        }
    }

    // Other writes take the group lock

    @Test
    void summarizeSagaWaitsForTheGroupsLock() {
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"summary\": \"s\"}");
        InProcessGroupLock groupLock = new InProcessGroupLock();
        try (GraphitiFixture.Env env = create(llm, null, groupLock, null)) {
            String group = newGroup();
            SagaNode saga = sagaWithOneEpisode(env.driver, group);

            GroupLock.Handle held = groupLock.acquire(group, CancellationToken.NONE);
            CompletableFuture<SagaNode> summarizing = env.graphiti.summarizeSaga(saga.getUuid());
            pause();
            assertFalse(summarizing.isDone());
            assertTrue(llm.snapshot().isEmpty());

            held.close();
            assertEquals("s", await(summarizing).getSummary());
        }
    }

    @Test
    void clearingEveryGroupWaitsForRunningWrites() {
        InProcessGroupLock groupLock = new InProcessGroupLock();
        try (GraphitiFixture.Env env = create(null, null, groupLock, null)) {
            String group = newGroup();
            Triplet t = new Triplet(group);
            env.driver.entityNodeOps().saveBulk(list(t.source, t.target));

            GroupLock.Handle held = groupLock.acquire(group, CancellationToken.NONE);
            CompletableFuture<Void> clearing = env.graphiti.clearData();
            pause();
            assertFalse(clearing.isDone());

            held.close();
            await(clearing);
            assertTrue(env.driver.entityNodeOps().getByGroupIds(list(group)).isEmpty());
        }
    }

    @Test
    void addTripletRejectsEntitiesFromAnotherGroup() {
        try (GraphitiFixture.Env env = create()) {
            String group = newGroup();
            String other = newGroup();
            Triplet t = new Triplet(group);
            Triplet foreign = new Triplet(other);

            failure(IllegalArgumentException.class, env.graphiti.addTriplet(t.source, t.edge, foreign.target));

            // An entity stored in another group under the given id is rejected too.
            Triplet t2 = new Triplet(group);
            EntityNode stored = new EntityNode(t2.target.getName(), other);
            stored.setUuid(t2.target.getUuid());
            stored.setCreatedAt(NOW);
            env.driver.entityNodeOps().save(stored);
            failure(IllegalArgumentException.class, env.graphiti.addTriplet(t2.source, t2.edge, t2.target));
            assertTrue(env.driver.entityEdgeOps().getByGroupIds(list(group)).isEmpty());
        }
    }

    @Test
    void buildCommunitiesWaitsForTheGroupsLock() {
        InProcessGroupLock groupLock = new InProcessGroupLock();
        try (GraphitiFixture.Env env = create(null, null, groupLock, null)) {
            String group = newGroup();

            GroupLock.Handle held = groupLock.acquire(group, CancellationToken.NONE);
            CompletableFuture<BuildCommunitiesResults> building = env.graphiti.buildCommunities(list(group));
            pause();
            assertFalse(building.isDone());

            held.close();
            await(building);
        }
    }

    @Test
    void removeEpisodeWaitsForTheGroupsLock() {
        InProcessGroupLock groupLock = new InProcessGroupLock();
        try (GraphitiFixture.Env env = create(null, null, groupLock, null)) {
            String group = newGroup();
            EpisodicNode stored = episode(group, "hello", NOW);
            env.driver.episodeNodeOps().save(stored);

            GroupLock.Handle held = groupLock.acquire(group, CancellationToken.NONE);
            CompletableFuture<Void> removing = env.graphiti.removeEpisode(stored.getUuid());
            pause();
            assertFalse(removing.isDone());
            assertEquals(1, env.driver.episodeNodeOps().getByGroupIds(list(group)).size());

            held.close();
            await(removing);
            assertTrue(env.driver.episodeNodeOps().getByGroupIds(list(group)).isEmpty());
        }
    }
}
