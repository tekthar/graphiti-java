// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Acceptance.Tests/Issue1Tests.cs (no upstream counterpart).

package com.tekthar.graphiti.acceptance;

import static com.tekthar.graphiti.acceptance.Fakes.list;
import static com.tekthar.graphiti.acceptance.Support.EVERYTHING;
import static com.tekthar.graphiti.acceptance.Support.JAN;
import static com.tekthar.graphiti.acceptance.Support.JUN;
import static com.tekthar.graphiti.acceptance.Support.KEYWORD_ONLY;
import static com.tekthar.graphiti.acceptance.Support.MAR;
import static com.tekthar.graphiti.acceptance.Support.WAIT_LIMIT;
import static com.tekthar.graphiti.acceptance.Support.add;
import static com.tekthar.graphiti.acceptance.Support.any;
import static com.tekthar.graphiti.acceptance.Support.entities;
import static com.tekthar.graphiti.acceptance.Support.episodes;
import static com.tekthar.graphiti.acceptance.Support.facts;
import static com.tekthar.graphiti.acceptance.Support.request;
import static com.tekthar.graphiti.acceptance.Support.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.AddEpisodeResults;
import com.tekthar.graphiti.AdvancedSearchOptions;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallGate;
import com.tekthar.graphiti.ModelCallInfo;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.NoGroupLock;
import com.tekthar.graphiti.SearchOptions;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedCall;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedEpisode;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedFact;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedLlm;
import com.tekthar.graphiti.llm.PromptTokenUsage;
import com.tekthar.graphiti.llm.TokenUsage;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchResults;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * AbpAgent's requirements, tekthar/graphiti-net#1. Each test is named after a criterion, runs through the public
 * {@link com.tekthar.graphiti.Graphiti} API with a scripted model, and runs in memory, on PostgreSQL and on Active
 * Objects.
 */
class Issue1Test {
    // ---- Done when: filtering ---------------------------------------------------------------------------------

    private static final ScriptedEpisode ALICE_ACME = new ScriptedEpisode("Alice works at Acme.",
            list("Alice", "Acme"), new ScriptedFact("Alice", "WORKS_AT", "Acme", "Alice works at Acme."));

    private static final ScriptedEpisode ALICE_TENNIS = new ScriptedEpisode("Alice plays tennis at the Riverside Club.",
            list("Alice", "Riverside Club"),
            new ScriptedFact("Alice", "PLAYS_AT", "Riverside Club", "Alice plays tennis at the Riverside Club."));

    private static final ScriptedEpisode BOB_GLOBEX = new ScriptedEpisode("Bob works at Globex.",
            list("Bob", "Globex"), new ScriptedFact("Bob", "WORKS_AT", "Globex", "Bob works at Globex."));

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void episodesInTwoGroupsWithOneFilteredOutReturnNeitherItsFactNorASummaryBuiltFromIt(String driver) {
        try (Harness h = Harness.create(driver, new ScriptedLlm(ALICE_ACME, ALICE_TENNIS, BOB_GLOBEX))) {
            String groupA = Harness.newGroup();
            String groupB = Harness.newGroup();
            add(h, groupA, ALICE_ACME.body, JAN);
            EpisodicNode hidden = add(h, groupA, ALICE_TENNIS.body, MAR).getEpisode();
            add(h, groupB, BOB_GLOBEX.body, JAN);
            String query = "Alice tennis Riverside Club Acme Bob works Globex";

            // Without the filter the hidden episode's fact and the summary built from it are found (the control).
            SearchResults open = h.graphiti.search(query, EVERYTHING,
                    AdvancedSearchOptions.builder().groupIds(list(groupA, groupB)).build()).join();
            assertTrue(any(open.getEdges(), e -> e.getFact().equals("Alice plays tennis at the Riverside Club.")));
            assertTrue(any(open.getNodes(), n -> n.getSummary().contains("tennis")));

            SearchResults filtered = h.graphiti.search(query, EVERYTHING, AdvancedSearchOptions.builder()
                    .groupIds(list(groupA, groupB)).episodeAccessFilter(new Support.HideEpisodes(hidden.getUuid()))
                    .build()).join();

            assertFalse(any(filtered.getEdges(), e -> e.getEpisodes().contains(hidden.getUuid())));
            assertFalse(any(filtered.getEdges(), e -> e.getFact().contains("tennis")));
            assertFalse(any(filtered.getNodes(), n -> n.getSummary().contains("tennis")
                    || n.getName().equals("Riverside Club")));
            assertFalse(any(filtered.getEpisodes(), e -> e.getUuid().equals(hidden.getUuid())));
            assertTrue(filtered.getCommunities().isEmpty());

            // What the caller may read is still there, from both groups.
            assertTrue(any(filtered.getEdges(), e -> e.getFact().equals("Alice works at Acme.")));
            assertTrue(any(filtered.getEdges(), e -> e.getFact().equals("Bob works at Globex.")));
        }
    }

    // ---- Done when: strict removal ----------------------------------------------------------------------------

    private static final ScriptedEpisode ALICE_WORKS = new ScriptedEpisode("Alice works at Acme.",
            list("Alice", "Acme"), new ScriptedFact("Alice", "WORKS_AT", "Acme", "Alice works at Acme."));

    private static final ScriptedEpisode REMOVED = new ScriptedEpisode(
            "Alice plays tennis with Carol at the Riverside Club.", list("Alice", "Carol", "Riverside Club"),
            new ScriptedFact("Alice", "PLAYS_TENNIS_WITH", "Carol", "Alice plays tennis with Carol."),
            new ScriptedFact("Alice", "MEMBER_OF", "Riverside Club", "Alice is a member of the Riverside Club."));

    // Restates a fact of the removed episode: the fact then lists both episodes, and its text is the removed
    // episode's.
    private static final ScriptedEpisode RESTATES = new ScriptedEpisode("Carol and Alice meet every Sunday.",
            list("Carol", "Alice"), new ScriptedFact("Alice", "PLAYS_TENNIS_WITH", "Carol",
                    "Alice and Carol meet on Sundays.", null, null, "Alice plays tennis with Carol."));

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void afterAStrictRemovalNoTextFromTheRemovedEpisodeIsLeftInAnyFactOrSummary(String driver) {
        try (Harness h = Harness.create(driver, new ScriptedLlm(ALICE_WORKS, REMOVED, RESTATES))) {
            String group = Harness.newGroup();
            add(h, group, ALICE_WORKS.body, JAN);
            EpisodicNode removed = add(h, group, REMOVED.body, MAR).getEpisode();
            AddEpisodeResults restated = add(h, group, RESTATES.body, JUN);

            // Before: the removed episode's text is in facts (one also listing the later episode) and in summaries.
            EntityEdge shared = single(facts(h, group), e -> e.getFact().equals("Alice plays tennis with Carol."));
            assertEquals(list(removed.getUuid(), restated.getEpisode().getUuid()), shared.getEpisodes());
            assertTrue(any(entities(h, group), n -> n.getName().equals("Carol") && n.getSummary().contains("tennis")));
            assertTrue(any(entities(h, group),
                    n -> n.getName().equals("Alice") && n.getSummary().contains("Riverside")));

            h.graphiti.removeEpisode(removed.getUuid(), true).join();

            List<String> removedText = new ArrayList<>(Arrays.asList("Riverside", "tennis"));
            for (ScriptedFact f : REMOVED.facts) {
                removedText.add(f.fact);
            }
            List<EntityEdge> facts = facts(h, group);
            List<EntityNode> entities = entities(h, group);
            for (String text : removedText) {
                assertFalse(any(facts, e -> e.getFact().contains(text)), text);
                assertFalse(any(entities, n -> n.getSummary().contains(text) || n.getName().contains(text)), text);
            }

            assertFalse(any(facts, e -> e.getEpisodes().contains(removed.getUuid())));
            assertFalse(any(episodes(h, group), e -> e.getUuid().equals(removed.getUuid())));

            // What other episodes say stays: their facts, and summaries rebuilt from them.
            assertTrue(any(facts, e -> e.getFact().equals("Alice works at Acme.")));
            assertEquals("Alice works at Acme. Carol and Alice meet every Sunday.",
                    single(entities, n -> n.getName().equals("Alice")).getSummary());
            assertEquals("Carol and Alice meet every Sunday.",
                    single(entities, n -> n.getName().equals("Carol")).getSummary());
        }
    }

    // ---- Done when: two concurrent adds -----------------------------------------------------------------------

    private static final ScriptedEpisode ALICE_CHESS = new ScriptedEpisode("Alice joined the chess club.",
            list("Alice", "chess club"),
            new ScriptedFact("Alice", "MEMBER_OF", "chess club", "Alice is a member of the chess club."));

    private static final ScriptedEpisode ALICE_BIKE = new ScriptedEpisode("Alice bought a new bike.",
            list("Alice", "bike"), new ScriptedFact("Alice", "OWNS", "bike", "Alice owns a new bike."));

    /** Holds every entity-extraction call until released, recording who got in. */
    private static final class ExtractionBlocker {
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicInteger entries = new AtomicInteger();
        final CountDownLatch firstEntered = new CountDownLatch(1);
        final CountDownLatch secondEntered = new CountDownLatch(1);
        private final CountDownLatch bothResolved = new CountDownLatch(2);

        /**
         * Also holds each add at fact extraction until both have got there, that is until both have resolved their
         * entities. Without the group lock this guarantees neither add saves before the other looks for duplicates;
         * with the lock it would deadlock, so only the no-lock control sets it.
         */
        private final boolean holdUntilBothResolvedEntities;

        ExtractionBlocker(boolean holdUntilBothResolvedEntities) {
            this.holdUntilBothResolvedEntities = holdUntilBothResolvedEntities;
        }

        void release() {
            release.countDown();
        }

        void onAnswer(String prompt, CancellationToken cancellationToken) {
            if (holdUntilBothResolvedEntities && "extract_edges.edge".equals(prompt)) {
                bothResolved.countDown();
                await(bothResolved);
                return;
            }
            if (!"extract_nodes.extract_message".equals(prompt)) {
                return;
            }
            int entry = entries.incrementAndGet();
            (entry == 1 ? firstEntered : secondEntered).countDown();
            await(release);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_LIMIT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException("Timed out after " + WAIT_LIMIT);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void twoConcurrentAddsToOneGroupMakeOneEntity(String driver) throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ALICE_CHESS, ALICE_BIKE);
        ExtractionBlocker blocker = new ExtractionBlocker(false);
        llm.beforeAnswer = blocker::onAnswer;
        try (Harness h = Harness.create(driver, llm)) { // the default group lock
            String group = Harness.newGroup();

            CompletableFuture<AddEpisodeResults> first = h.graphiti.addEpisode(
                    request(group, ALICE_CHESS.body, JAN, null, null));
            await(blocker.firstEntered);
            CompletableFuture<AddEpisodeResults> second = h.graphiti.addEpisode(
                    request(group, ALICE_BIKE.body, JAN, null, null));

            // Both calls are in flight; the second waits for the group while the first is inside a model call.
            Thread.sleep(300);
            assertFalse(second.isDone());
            assertEquals(1, blocker.secondEntered.getCount());

            blocker.release();
            List<AddEpisodeResults> results = Arrays.asList(Support.await(first), Support.await(second));

            EntityNode alice = single(entities(h, group), n -> n.getName().equals("Alice"));
            for (AddEpisodeResults r : results) {
                assertTrue(any(r.getNodes(), n -> n.getUuid().equals(alice.getUuid())));
            }
            for (EntityEdge e : facts(h, group)) {
                assertEquals(alice.getUuid(), e.getSourceNodeUuid());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void controlWithoutTheGroupLockTwoConcurrentAddsCanMakeTwoEntities(String driver) {
        ScriptedLlm llm = new ScriptedLlm(ALICE_CHESS, ALICE_BIKE);
        ExtractionBlocker blocker = new ExtractionBlocker(true);
        llm.beforeAnswer = blocker::onAnswer;
        try (Harness h = Harness.create(driver, llm, NoGroupLock.INSTANCE, null, null)) {
            String group = Harness.newGroup();

            CompletableFuture<AddEpisodeResults> first = h.graphiti.addEpisode(
                    request(group, ALICE_CHESS.body, JAN, null, null));
            await(blocker.firstEntered);
            CompletableFuture<AddEpisodeResults> second = h.graphiti.addEpisode(
                    request(group, ALICE_BIKE.body, JAN, null, null));
            await(blocker.secondEntered); // both are inside extraction at once

            blocker.release();
            Support.await(first);
            Support.await(second);

            long alices = entities(h, group).stream().filter(n -> n.getName().equals("Alice")).count();
            assertEquals(2, alices);
        }
    }

    // ---- Done when: call context and token usage --------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void aModelCallReceivesTheEpisodesGroupIdAndMetadataAndAddEpisodeReportsItsTokens(String driver) {
        try (Harness h = Harness.create(driver, new ScriptedLlm(ALICE_ACME, BOB_GLOBEX))) {
            String group = Harness.newGroup();
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("tenant", "t-7");
            metadata.put("conversation", "c-42");

            add(h, group, BOB_GLOBEX.body, JAN); // an earlier call, whose tokens must not be counted below
            int callsBefore = h.llm.calls().size();
            int embeddingsBefore = h.embedder.contexts().size();
            AddEpisodeResults result = add(h, group, ALICE_ACME.body, MAR, metadata);

            List<ScriptedCall> calls = h.llm.calls().subList(callsBefore, h.llm.calls().size());
            assertTrue(any(calls, c -> c.promptName.equals("extract_nodes.extract_message")));
            assertTrue(any(calls, c -> c.promptName.equals("extract_edges.edge")));
            for (ScriptedCall call : calls) {
                assertNotNull(call.context);
                assertEquals("add_episode", call.context.getOperation());
                assertEquals(group, call.context.getGroupId());
                assertEquals(result.getEpisode().getUuid(), call.context.getEpisodeUuid());
                assertNotNull(call.context.getEpisodeMetadata());
                assertEquals("t-7", call.context.getEpisodeMetadata().get("tenant"));
                assertEquals("c-42", call.context.getEpisodeMetadata().get("conversation"));
                assertEquals(call.promptName, call.context.getPromptName());
            }
            List<GraphitiCallContext> embeddings = h.embedder.contexts().subList(embeddingsBefore,
                    h.embedder.contexts().size());
            assertFalse(embeddings.isEmpty());
            for (GraphitiCallContext context : embeddings) {
                assertNotNull(context);
                assertEquals(group, context.getGroupId());
            }

            assertEquals(new TokenUsage(calls.size() * ScriptedLlm.INPUT_TOKENS_PER_CALL,
                    calls.size() * ScriptedLlm.OUTPUT_TOKENS_PER_CALL), result.getTokenUsage());
            long callCount = 0;
            for (PromptTokenUsage p : result.getTokenUsageByPrompt().values()) {
                callCount += p.getCallCount();
            }
            assertEquals(calls.size(), callCount);
            assertEquals(1, result.getTokenUsageByPrompt().get("extract_nodes.extract_message").getCallCount());
        }
    }

    // ---- Done when: Arabic keyword search ---------------------------------------------------------------------

    private static final ScriptedEpisode ARABIC = new ScriptedEpisode("تعمل سارة في شركة النور للبرمجيات في القاهرة.",
            list("سارة", "شركة النور", "القاهرة"),
            new ScriptedFact("سارة", "WORKS_AT", "شركة النور", "سارة تعمل في شركة النور."),
            new ScriptedFact("شركة النور", "LOCATED_IN", "القاهرة", "مقر شركة النور في القاهرة."));

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void anArabicEpisodeCanBeFoundByKeywordSearch(String driver) {
        String group = Harness.newGroup();
        try (Harness h = Harness.create(driver, new ScriptedLlm(ARABIC), null, null,
                Collections.singletonMap(group, "arabic"))) {
            EpisodicNode episode = add(h, group, ARABIC.body, JAN).getEpisode();

            SearchResults results = h.graphiti.search("شركة النور", KEYWORD_ONLY,
                    AdvancedSearchOptions.builder().groupIds(list(group)).build()).join();

            assertTrue(any(results.getEdges(), e -> e.getFact().equals("سارة تعمل في شركة النور.")));
            assertTrue(any(results.getNodes(), n -> n.getName().equals("شركة النور")));
            assertTrue(any(results.getEpisodes(), e -> e.getUuid().equals(episode.getUuid())));
        }
    }

    // ---- Also from #1 -----------------------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void entitiesNeverMergeAcrossGroups(String driver) {
        try (Harness h = Harness.create(driver, new ScriptedLlm(ALICE_ACME))) {
            String groupA = Harness.newGroup();
            String groupB = Harness.newGroup();

            AddEpisodeResults a = add(h, groupA, ALICE_ACME.body, JAN);
            AddEpisodeResults b = add(h, groupB, ALICE_ACME.body, JAN); // the same text, in another group

            List<EntityNode> inA = entities(h, groupA);
            List<EntityNode> inB = entities(h, groupB);
            assertEquals(list("Acme", "Alice"), sortedNames(inA));
            assertEquals(list("Acme", "Alice"), sortedNames(inB));
            Set<String> uuidsA = uuids(inA);
            for (EntityNode n : inB) {
                assertFalse(uuidsA.contains(n.getUuid()));
            }
            for (EntityNode n : b.getNodes()) {
                assertEquals(groupB, n.getGroupId());
            }

            EntityEdge factB = single(facts(h, groupB));
            assertEquals(list(b.getEpisode().getUuid()), factB.getEpisodes());
            assertTrue(uuids(inB).contains(factB.getSourceNodeUuid()));
            EntityEdge factA = single(facts(h, groupA));
            assertEquals(list(a.getEpisode().getUuid()), factA.getEpisodes());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void oneSearchNamesSeveralGroupsAndResultsCarryTheirGroupIdAndEpisodeIds(String driver) {
        try (Harness h = Harness.create(driver, new ScriptedLlm(ALICE_ACME, BOB_GLOBEX))) {
            String groupA = Harness.newGroup();
            String groupB = Harness.newGroup();
            String other = Harness.newGroup();
            AddEpisodeResults a = add(h, groupA, ALICE_ACME.body, JAN);
            AddEpisodeResults b = add(h, groupB, BOB_GLOBEX.body, JAN);
            add(h, other, BOB_GLOBEX.body, JAN); // a group not named in the search

            List<EntityEdge> facts = h.graphiti.search("Alice Bob works Acme Globex",
                    SearchOptions.builder().groupIds(list(groupA, groupB)).build()).join();

            EntityEdge fromA = single(facts, e -> e.getGroupId().equals(groupA));
            assertEquals("Alice works at Acme.", fromA.getFact());
            assertEquals(list(a.getEpisode().getUuid()), fromA.getEpisodes());
            EntityEdge fromB = single(facts, e -> e.getGroupId().equals(groupB));
            assertEquals(list(b.getEpisode().getUuid()), fromB.getEpisodes());
            assertFalse(any(facts, e -> e.getGroupId().equals(other)));

            // Entities carry their group, and with an access filter the episodes behind them.
            SearchResults results = h.graphiti.search("Alice Bob Acme Globex", EVERYTHING, AdvancedSearchOptions
                    .builder().groupIds(list(groupA, groupB)).episodeAccessFilter(new Support.HideEpisodes())
                    .build()).join();
            assertTrue(any(results.getNodes(), n -> n.getGroupId().equals(groupA)));
            assertTrue(any(results.getNodes(), n -> n.getGroupId().equals(groupB)));
            assertNotNull(results.getNodeEpisodeUuids());
            for (EntityNode n : results.getNodes()) {
                assertEquals(list(n.getGroupId().equals(groupA) ? a.getEpisode().getUuid()
                        : b.getEpisode().getUuid()), results.getNodeEpisodeUuids().get(n.getUuid()));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void hostDataGoesInEpisodeMetadata(String driver) {
        try (Harness h = Harness.create(driver, new ScriptedLlm(ALICE_ACME))) {
            String group = Harness.newGroup();
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("tenant", "t-7");
            metadata.put("message_id", "m-1001");

            AddEpisodeResults added = add(h, group, ALICE_ACME.body, JAN, metadata);

            EpisodicNode stored = h.graphiti.getNodes().getEpisode().getByUuid(added.getEpisode().getUuid()).join();
            assertNotNull(stored.getEpisodeMetadata());
            assertEquals("t-7", String.valueOf(stored.getEpisodeMetadata().get("tenant")));
            assertEquals("m-1001", String.valueOf(stored.getEpisodeMetadata().get("message_id")));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void cancellationIsHonouredBetweenSteps(String driver) {
        CancellationToken cancellation = new CancellationToken();
        ScriptedLlm llm = new ScriptedLlm(ALICE_ACME);
        // Cancel while entity extraction runs; the step finishes, the next must not start.
        llm.beforeAnswer = (prompt, token) -> {
            if ("extract_nodes.extract_message".equals(prompt)) {
                cancellation.cancel();
            }
        };
        try (Harness h = Harness.create(driver, llm)) {
            String group = Harness.newGroup();

            CompletableFuture<AddEpisodeResults> future = h.graphiti.addEpisode(
                    request(group, ALICE_ACME.body, JAN, null, null), cancellation);
            Throwable thrown = assertThrows(Throwable.class, future::join);
            if (thrown instanceof CompletionException) {
                thrown = thrown.getCause();
            }
            assertInstanceOf(CancellationException.class, thrown);

            List<String> prompts = new ArrayList<>();
            for (ScriptedCall c : h.llm.calls()) {
                prompts.add(c.promptName);
            }
            assertEquals(list("extract_nodes.extract_message"), prompts);
            assertTrue(episodes(h, group).isEmpty());
            assertTrue(entities(h, group).isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void aBudgetHookCanRefuseAModelCallAndTheEpisodeStaysSavedUnprocessedAndCanBeProcessedLater(String driver) {
        AtomicBoolean budgetLeft = new AtomicBoolean(false);
        List<ModelCallInfo> refused = Collections.synchronizedList(new ArrayList<>());
        ModelCallGate gate = (call, token) -> {
            if (!budgetLeft.get()) {
                refused.add(call);
            }
            return budgetLeft.get();
        };
        try (Harness h = Harness.create(driver, new ScriptedLlm(ALICE_ACME), null, gate, null)) {
            String group = Harness.newGroup();

            ModelCallRefusedException error = assertThrows(ModelCallRefusedException.class,
                    () -> add(h, group, ALICE_ACME.body, JAN, Collections.singletonMap("tenant", "t-7")));

            assertTrue(h.llm.calls().isEmpty());
            assertEquals(group, error.getCall().getGroupId());
            assertNotNull(error.getCall().getEpisodeMetadata());
            assertEquals("t-7", error.getCall().getEpisodeMetadata().get("tenant"));
            assertNotNull(error.getEpisodeUuid());
            EpisodicNode saved = single(episodes(h, group));
            assertEquals(error.getEpisodeUuid(), saved.getUuid());
            assertEquals(ALICE_ACME.body, saved.getContent());
            assertTrue(saved.getEntityEdges().isEmpty());
            assertTrue(entities(h, group).isEmpty());
            assertTrue(facts(h, group).isEmpty());

            // Later, with budget: process the stored episode by its id.
            budgetLeft.set(true);
            AddEpisodeResults processed = add(h, group, "", JAN, null, error.getEpisodeUuid(), null);

            assertEquals(error.getEpisodeUuid(), processed.getEpisode().getUuid());
            assertEquals(error.getEpisodeUuid(), single(episodes(h, group)).getUuid());
            EntityEdge fact = single(h.graphiti.search("Alice works at Acme",
                    SearchOptions.builder().groupIds(list(group)).build()).join());
            assertEquals(list(error.getEpisodeUuid()), fact.getEpisodes());
        }
    }

    private static List<String> sortedNames(List<EntityNode> nodes) {
        List<String> names = new ArrayList<>();
        for (EntityNode n : nodes) {
            names.add(n.getName());
        }
        Collections.sort(names);
        return names;
    }

    private static Set<String> uuids(List<EntityNode> nodes) {
        Set<String> uuids = new HashSet<>();
        for (EntityNode n : nodes) {
            uuids.add(n.getUuid());
        }
        return uuids;
    }
}
