// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: the CompletableFuture shape of the public API (graphiti-net returns Tasks).

package com.tekthar.graphiti;

import static com.tekthar.graphiti.GraphitiFixture.NOW;
import static com.tekthar.graphiti.GraphitiFixture.await;
import static com.tekthar.graphiti.GraphitiFixture.create;
import static com.tekthar.graphiti.GraphitiFixture.failure;
import static com.tekthar.graphiti.GraphitiFixture.list;
import static com.tekthar.graphiti.GraphitiFixture.newGroup;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.llm.TokenUsage;
import com.tekthar.graphiti.models.SagaNode;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.utils.Futures;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AsyncApiTest {
    private static final String NO_ENTITIES = "{\"extracted_entities\": [], \"edges\": []}";

    private static AddEpisodeRequest request(String group) {
        return AddEpisodeRequest.builder("n", "Alice likes Bob", "desc", NOW).groupId(group).build();
    }

    @Test
    void exceptionsSurfaceThroughTheFutureUnwrapped() {
        try (GraphitiFixture.Env env = create()) {
            CompletableFuture<AddEpisodeResults> future =
                    env.graphiti.addEpisode(AddEpisodeRequest.builder("n", "b", "d", NOW).groupId("bad group!").build());

            CompletionException joined = assertThrows(CompletionException.class, future::join);
            assertInstanceOf(GroupIdValidationException.class, joined.getCause());
            ExecutionException got = assertThrows(ExecutionException.class, future::get);
            assertInstanceOf(GroupIdValidationException.class, got.getCause());
            assertTrue(future.isCompletedExceptionally());
            assertFalse(future.isCancelled());

            // Argument errors do not throw synchronously either.
            CompletableFuture<SagaNode> nullSaga = env.graphiti.summarizeSaga(null);
            failure(NullPointerException.class, nullSaga);
        }
    }

    @Test
    void aRejectingExecutorFailsTheFuture() {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.shutdown();
        try (GraphitiFixture.Env env = create(GraphitiFixture.builder(null, null, null, null).executor(executor))) {
            failure(RejectedExecutionException.class, env.graphiti.search("Alice"));
            assertSame(executor, env.graphiti.getExecutor());
        }
    }

    @Test
    void operationsRunOnTheConfiguredExecutor() {
        AtomicReference<String> threadName = new AtomicReference<>();
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> new Thread(r, "host-executor"));
        try {
            ScriptedLlmClient llm = new ScriptedLlmClient(call -> {
                threadName.set(Thread.currentThread().getName());
                return NO_ENTITIES;
            });
            try (GraphitiFixture.Env env = create(GraphitiFixture.builder(llm, null, null, null).executor(executor))) {
                await(env.graphiti.addEpisode(request(newGroup())));
                assertEquals("host-executor", threadName.get());

                // The call context does not leak into the executor's thread after the operation.
                AtomicReference<GraphitiCallContext> leaked = new AtomicReference<>();
                CompletableFuture.runAsync(() -> leaked.set(GraphitiCallContext.current()), executor).join();
                assertNull(leaked.get());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cancellingTheFutureStopsThePipeline() throws InterruptedException {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<CancellationToken> seenToken = new AtomicReference<>();
        ScriptedLlmClient llm = new ScriptedLlmClient(call -> {
            seenToken.set(call.token);
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "{\"extracted_entities\": [{\"name\": \"Alice\", \"entity_type_id\": 0}]}";
        });
        InProcessGroupLock groupLock = new InProcessGroupLock();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try (GraphitiFixture.Env env = create(GraphitiFixture.builder(llm, null, groupLock, null)
                .executor(executor))) {
            String group = newGroup();
            CompletableFuture<AddEpisodeResults> future = env.graphiti.addEpisode(request(group));
            assertTrue(entered.await(10, TimeUnit.SECONDS));

            assertTrue(future.cancel(true));
            assertTrue(seenToken.get().isCancellationRequested());
            release.countDown();

            // Wait for the operation's body to finish.
            executor.shutdown();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

            assertTrue(future.isCancelled());
            failure(CancellationException.class, future);
            // The pipeline stopped after the call in flight: nothing else asked the LLM, and nothing was saved.
            assertEquals(1, llm.snapshot().size());
            assertTrue(env.driver.episodeNodeOps().getByGroupIds(list(group)).isEmpty());
            assertTrue(env.driver.entityNodeOps().getByGroupIds(list(group)).isEmpty());
            // The group lock was released.
            assertEquals(0, groupLock.activeGroups());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void cancellingTheCallersTokenStopsTheOperation() throws InterruptedException {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ScriptedLlmClient llm = new ScriptedLlmClient(call -> {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return NO_ENTITIES;
        });
        try (GraphitiFixture.Env env = create(llm)) {
            CancellationToken token = new CancellationToken();
            String group = newGroup();
            CompletableFuture<AddEpisodeResults> future = env.graphiti.addEpisode(request(group), token);
            assertTrue(entered.await(10, TimeUnit.SECONDS));

            token.cancel();
            release.countDown();

            failure(CancellationException.class, future);
            assertTrue(future.isCancelled());
        }
    }

    @Test
    void cancellingAWaitForTheGroupLockGivesItUp() {
        InProcessGroupLock groupLock = new InProcessGroupLock();
        try (GraphitiFixture.Env env = create(new ScriptedLlmClient(NO_ENTITIES), null, groupLock, null)) {
            String group = newGroup();
            GroupLock.Handle held = groupLock.acquire(group, CancellationToken.NONE);
            CompletableFuture<AddEpisodeResults> waiting = env.graphiti.addEpisode(request(group));
            GraphitiFixture.pause();
            waiting.cancel(false);
            GraphitiFixture.pause();
            held.close();

            // The next write to the group goes ahead.
            await(env.graphiti.addEpisode(request(group)));
            assertEquals(1, env.driver.episodeNodeOps().getByGroupIds(list(group)).size());
        }
    }

    @Test
    void callContextAndTokenUsageArePerCallUnderConcurrentCalls() {
        // Every call waits until four are in flight, so the operations overlap; tokens depend on the call's group.
        int concurrent = 4;
        CountDownLatch inFlight = new CountDownLatch(concurrent);
        AtomicInteger firstCalls = new AtomicInteger();
        ScriptedLlmClient llm = new ScriptedLlmClient(call -> {
            if (firstCalls.getAndIncrement() < concurrent) {
                inFlight.countDown();
                try {
                    inFlight.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return NO_ENTITIES;
        });
        String groupA = newGroup();
        String groupB = newGroup();
        llm.inputTokensPerCall = call -> call.context.getGroupId().startsWith(groupA) ? 100 : 200;
        llm.outputTokensPerCall = call -> 1;
        try (GraphitiFixture.Env env = create(llm)) {
            List<CompletableFuture<AddEpisodeResults>> futures = new ArrayList<>();
            // Two per group, on different groups so the group lock does not serialise them.
            futures.add(env.graphiti.addEpisode(request(groupA)));
            futures.add(env.graphiti.addEpisode(request(groupB)));
            String groupC = groupA + "c";
            String groupD = groupB + "d";
            futures.add(env.graphiti.addEpisode(request(groupC)));
            futures.add(env.graphiti.addEpisode(request(groupD)));

            List<AddEpisodeResults> results = new ArrayList<>();
            for (CompletableFuture<AddEpisodeResults> f : futures) {
                results.add(await(f));
            }

            String[] groups = {groupA, groupB, groupC, groupD};
            long totalInput = 0;
            long totalCalls = 0;
            for (int i = 0; i < groups.length; i++) {
                String group = groups[i];
                AddEpisodeResults r = results.get(i);
                long perCall = group.startsWith(groupA) ? 100 : 200;
                long calls = llm.snapshot().stream().filter(c -> group.equals(c.context.getGroupId())).count();
                assertTrue(calls > 0);
                assertEquals(group, r.getEpisode().getGroupId());
                assertEquals(new TokenUsage(perCall * calls, calls), r.getTokenUsage());
                assertEquals(1, r.getTokenUsageByPrompt().get(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE)
                        .getCallCount());
                totalInput += perCall * calls;
                totalCalls += calls;
            }
            assertEquals(new TokenUsage(totalInput, totalCalls), env.graphiti.getTokenTracker().getTotalUsage());
            for (ScriptedLlmClient.Call call : llm.snapshot()) {
                assertEquals("add_episode", call.context.getOperation());
                assertTrue(call.text().contains("Alice likes Bob"));
            }
            assertNull(GraphitiCallContext.current());
        }
    }

    @Test
    void namespaceOperationsAreFutures() {
        try (GraphitiFixture.Env env = create()) {
            String group = newGroup();
            CompletableFuture<List<com.tekthar.graphiti.models.EntityNode>> nodes =
                    env.graphiti.getNodes().getEntity().getByGroupIds(list(group));
            assertTrue(await(nodes).isEmpty());
            failure(NodeNotFoundException.class, env.graphiti.getNodes().getEntity().getByUuid("missing"));
            failure(NullPointerException.class, env.graphiti.getNodes().getEntity().save(null));
        }
    }

    @Test
    void futuresUnwrapsCompletionWrappers() {
        IllegalStateException original = new IllegalStateException("x");
        assertSame(original, Futures.unwrap(new CompletionException(new ExecutionException(original))));
        assertSame(original, Futures.unwrap(original));
    }
}
