// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/test_saga_refetch_episode_uuids.py and tests/test_saga_summary_budget.py (Graphiti v0.31.2), by
// way of graphiti-net's tests/GraphitiNet.Core.Tests/Graphiti/SagaTests.cs.

package com.tekthar.graphiti;

import static com.tekthar.graphiti.GraphitiFixture.await;
import static com.tekthar.graphiti.GraphitiFixture.create;
import static com.tekthar.graphiti.GraphitiFixture.failure;
import static com.tekthar.graphiti.GraphitiFixture.list;
import static com.tekthar.graphiti.GraphitiFixture.newGroup;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.SagaNode;
import com.tekthar.graphiti.prompts.ChatPrompt;
import com.tekthar.graphiti.prompts.ChatPromptBuilder;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.prompts.PromptLibrary;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.utils.TextUtils;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class SagaTest {
    private static final String UPDATED_SUMMARY = "{\"summary\": \"updated summary\"}";

    private static OffsetDateTime dt(int minute) {
        return OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC).plusMinutes(minute);
    }

    private static String repeat(char c, int n) {
        return String.valueOf(c).repeat(n);
    }

    /** An episode given as (content, valid_at minute, created_at minute). */
    private static final class Ep {
        final String content;
        final int validAt;
        final int createdAt;

        Ep(String content, int validAt, int createdAt) {
            this.content = content;
            this.validAt = validAt;
            this.createdAt = createdAt;
        }
    }

    private static SagaNode sagaWithEpisodes(InMemoryGraphDriver driver, String group, List<Ep> episodes) {
        SagaNode saga = new SagaNode("test saga", group);
        saga.setCreatedAt(dt(0));
        driver.sagaNodeOps().save(saga);
        for (Ep e : episodes) {
            EpisodicNode episode = new EpisodicNode("e", group, EpisodeType.MESSAGE, "", e.content, dt(e.validAt));
            episode.setCreatedAt(dt(e.createdAt));
            driver.episodeNodeOps().save(episode);
            driver.hasEpisodeEdgeOps().save(new HasEpisodeEdge(group, saga.getUuid(), episode.getUuid(), dt(0)));
        }
        return saga;
    }

    private static List<Ep> defaultEpisodes() {
        return list(new Ep(repeat('a', 40), 1, 11), new Ep(repeat('b', 40), 2, 12), new Ep(repeat('c', 40), 3, 13));
    }

    private static List<Ep> repeated(int count, int length, int createdOffset) {
        List<Ep> episodes = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            episodes.add(new Ep(repeat(length == 1000 ? 'e' : 'x', length), i, createdOffset + i));
        }
        return episodes;
    }

    private static int utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    @Test
    void budgetConstantsMatchUpstream() {
        assertEquals(20, Graphiti.MAX_SAGA_EPISODES_FOR_SUMMARY);
        assertEquals(100_000, Graphiti.SAGA_SUMMARY_MAX_EPISODE_CHARS);
        assertEquals(8192, Graphiti.SAGA_SUMMARY_MAX_TOKENS);
        assertEquals(4000, TextUtils.SAGA_SUMMARY_MAX_CHARS);
    }

    @Test
    void selectionRespectsTheCharacterBudget() {
        SagaEpisodeSelection selection = Graphiti.selectSagaSummaryEpisodes(list(
                new SagaEpisodeContent(repeat('a', 40), null, dt(1)),
                new SagaEpisodeContent(repeat('b', 40), null, dt(2)),
                new SagaEpisodeContent(repeat('c', 40), null, dt(3))), 90);
        assertEquals(list(repeat('a', 40), repeat('b', 40)), selection.getSelected().stream()
                .map(SagaEpisodeContent::getContent).collect(Collectors.toList()));
        assertEquals(list(dt(1), dt(2)), selection.getSelected().stream().map(SagaEpisodeContent::getCreatedAt)
                .collect(Collectors.toList()));
        assertEquals(80, selection.getSelectedBytes());
        assertTrue(selection.isDropped());
    }

    @Test
    void selectionCountsCharactersNotUtf8Bytes() {
        SagaEpisodeSelection selection = Graphiti.selectSagaSummaryEpisodes(list(
                new SagaEpisodeContent(repeat('é', 10), null, dt(1)),
                new SagaEpisodeContent(repeat('a', 10), null, dt(2))), 15);
        assertEquals(list(repeat('é', 10)), selection.getSelected().stream().map(SagaEpisodeContent::getContent)
                .collect(Collectors.toList()));
        assertEquals(utf8(repeat('é', 10)), selection.getSelectedBytes());
        assertTrue(selection.isDropped());
    }

    @Test
    void selectionTruncatesAnOversizedFirstEpisode() {
        SagaEpisodeSelection selection = Graphiti.selectSagaSummaryEpisodes(list(
                new SagaEpisodeContent(repeat('é', 10), null, dt(1))), 7);
        assertEquals(list(repeat('é', 7)), selection.getSelected().stream().map(SagaEpisodeContent::getContent)
                .collect(Collectors.toList()));
        assertEquals(utf8(repeat('é', 7)), selection.getSelectedBytes());
        assertTrue(selection.isDropped());
    }

    @Test
    void getOrCreateSagaRefetchPreservesEpisodeUuids() {
        try (GraphitiFixture.Env env = create()) {
            SagaNode existing = new SagaNode("my-saga", "g1");
            existing.setCreatedAt(dt(0));
            existing.setFirstEpisodeUuid("ep-1");
            existing.setLastEpisodeUuid("ep-2");
            env.driver.sagaNodeOps().save(existing);

            SagaNode saga = env.graphiti.getOrCreateSaga("my-saga", "g1", dt(5), null);

            assertEquals(existing.getUuid(), saga.getUuid());
            assertEquals("ep-1", saga.getFirstEpisodeUuid());
            assertEquals("ep-2", saga.getLastEpisodeUuid());
            assertEquals(1, env.driver.sagaNodeOps().getByGroupIds(list("g1")).size());
        }
    }

    @Test
    void getOrCreateSagaCreatesWhenAbsent() {
        try (GraphitiFixture.Env env = create()) {
            SagaNode saga = env.graphiti.getOrCreateSaga("new-saga", "g1", dt(5), null);

            assertEquals("new-saga", saga.getName());
            assertNull(saga.getFirstEpisodeUuid());
            assertNull(saga.getLastEpisodeUuid());
            assertEquals(dt(5), saga.getCreatedAt());
            assertEquals(saga.getUuid(), env.driver.sagaNodeOps().getByUuid(saga.getUuid()).getUuid());
        }
    }

    @Test
    void cursorAdvancesOnlyToTheLatestSelectedEpisode() {
        ScriptedLlmClient llm = new ScriptedLlmClient(UPDATED_SUMMARY);
        try (GraphitiFixture.Env env = create(llm)) {
            env.graphiti.setSagaSummaryEpisodeCharBudget(90);
            SagaNode stored = sagaWithEpisodes(env.driver, newGroup(), defaultEpisodes());

            SagaNode saga = await(env.graphiti.summarizeSaga(stored.getUuid()));

            assertEquals("updated summary", saga.getSummary());
            assertEquals(dt(12), saga.getLastSummarizedAt());
            assertEquals(dt(2), saga.getLastSummarizedEpisodeValidAt());
            assertEquals(3, saga.getSummaryEpisodesFetched());
            assertEquals(2, saga.getSummaryEpisodesSelected());
            assertEquals(1, saga.getSummaryEpisodesSkipped());
            assertEquals(80, saga.getSummarySelectedEpisodeBytes());
            assertEquals(1, llm.snapshot().size());
            assertEquals(Graphiti.SAGA_SUMMARY_MAX_TOKENS, llm.snapshot().get(0).maxTokens);

            SagaNode reloaded = env.driver.sagaNodeOps().getByUuid(stored.getUuid());
            assertEquals("updated summary", reloaded.getSummary());
            assertEquals(dt(12), reloaded.getLastSummarizedAt());

            // The next run starts after the cursor: only the third episode is left.
            await(env.graphiti.summarizeSaga(stored.getUuid()));
            String second = llm.snapshot().get(1).text();
            assertTrue(second.contains(repeat('c', 40)));
            assertFalse(second.contains(repeat('a', 40)));
        }
    }

    @Test
    void watermarkAdvancesForAPartialFetchWindow() {
        try (GraphitiFixture.Env env = create(new ScriptedLlmClient(UPDATED_SUMMARY))) {
            env.graphiti.setSagaSummaryEpisodeCharBudget(5_000);
            SagaNode stored = sagaWithEpisodes(env.driver, newGroup(), repeated(20, 1_000, 10));

            SagaNode saga = await(env.graphiti.summarizeSaga(stored.getUuid()));

            assertEquals(20, saga.getSummaryEpisodesFetched());
            assertEquals(5, saga.getSummaryEpisodesSelected());
            assertEquals(15, saga.getSummaryEpisodesSkipped());
            assertEquals(dt(15), saga.getLastSummarizedAt());
            assertEquals(dt(5), saga.getLastSummarizedEpisodeValidAt());
        }
    }

    @Test
    void storedSummaryIsCutToTheMaximum() {
        String longSummary = "Kept sentence. " + repeat('x', TextUtils.SAGA_SUMMARY_MAX_CHARS + 50) + " Dropped.";
        ScriptedLlmClient llm = new ScriptedLlmClient("{\"summary\": \"" + longSummary + "\"}");
        try (GraphitiFixture.Env env = create(llm)) {
            SagaNode stored = sagaWithEpisodes(env.driver, newGroup(), defaultEpisodes());

            SagaNode saga = await(env.graphiti.summarizeSaga(stored.getUuid()));

            assertTrue(saga.getSummary().length() <= TextUtils.SAGA_SUMMARY_MAX_CHARS);
            assertTrue(saga.getSummary().startsWith("Kept sentence."));
            assertFalse(saga.getSummary().contains("Dropped."));
            assertEquals(Graphiti.SAGA_SUMMARY_MAX_TOKENS, llm.snapshot().get(0).maxTokens);
        }
    }

    @Test
    void cursorFollowsCreatedAtNotValidAt() {
        try (GraphitiFixture.Env env = create(new ScriptedLlmClient(UPDATED_SUMMARY))) {
            env.graphiti.setSagaSummaryEpisodeCharBudget(50);
            SagaNode stored = sagaWithEpisodes(env.driver, newGroup(), list(
                    new Ep("regular earlier ingestion", 20, 9),
                    new Ep("backfill newer ingestion but older valid_at", 1, 10)));

            SagaNode saga = await(env.graphiti.summarizeSaga(stored.getUuid()));

            assertEquals("updated summary", saga.getSummary());
            assertEquals(dt(9), saga.getLastSummarizedAt());
            assertEquals(dt(20), saga.getLastSummarizedEpisodeValidAt());
        }
    }

    @Test
    void promptOrdersSelectedEpisodesByValidAt() {
        ScriptedLlmClient llm = new ScriptedLlmClient(UPDATED_SUMMARY);
        try (GraphitiFixture.Env env = create(llm)) {
            env.graphiti.setSagaSummaryEpisodeCharBudget(200);
            SagaNode stored = sagaWithEpisodes(env.driver, newGroup(), list(
                    new Ep("regular earlier ingestion", 20, 9),
                    new Ep("backfill newer ingestion but older valid_at", 1, 10)));

            await(env.graphiti.summarizeSaga(stored.getUuid()));

            String user = llm.snapshot().get(0).messages.get(1).getContent();
            assertTrue(user.indexOf("backfill newer ingestion") < user.indexOf("regular earlier ingestion"));
        }
    }

    @Test
    void oversizedFirstEpisodeIsTruncatedAndTheCursorAdvances() {
        try (GraphitiFixture.Env env = create(new ScriptedLlmClient(UPDATED_SUMMARY))) {
            env.graphiti.setSagaSummaryEpisodeCharBudget(10);
            SagaNode stored = sagaWithEpisodes(env.driver, newGroup(), defaultEpisodes());

            SagaNode saga = await(env.graphiti.summarizeSaga(stored.getUuid()));

            assertEquals(dt(11), saga.getLastSummarizedAt());
            assertEquals(3, saga.getSummaryEpisodesFetched());
            assertEquals(1, saga.getSummaryEpisodesSelected());
            assertEquals(2, saga.getSummaryEpisodesSkipped());
            assertEquals(10, saga.getSummarySelectedEpisodeBytes());
        }
    }

    @Test
    void promptStaysUnderTheContextCap() {
        ScriptedLlmClient llm = new ScriptedLlmClient(UPDATED_SUMMARY);
        try (GraphitiFixture.Env env = create(llm)) {
            env.graphiti.setSagaSummaryPromptByteBudget(12_000);
            env.graphiti.setSagaSummaryEpisodeCharBudget(12_000);
            List<Ep> episodes = new ArrayList<>();
            for (int i = 1; i <= 7; i++) {
                episodes.add(new Ep(repeat('x', 4_000), i, i));
            }
            SagaNode stored = sagaWithEpisodes(env.driver, newGroup(), episodes);

            SagaNode saga = await(env.graphiti.summarizeSaga(stored.getUuid()));

            assertTrue(saga.getSummaryEpisodesSelected() < 7);
            assertTrue(saga.getSummaryEpisodesSkipped() > 0);
            assertEquals(dt(saga.getSummaryEpisodesSelected()), saga.getLastSummarizedAt());
            // The budget is measured on the prompt before the client appends the schema and language instruction, as
            // upstream measures it.
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("saga_name", "test saga");
            context.put("existing_summary", "");
            context.put("episodes", new ArrayList<>(Collections.nCopies(saga.getSummaryEpisodesSelected(),
                    repeat('x', 4_000))));
            List<Message> prompt = PromptLibrary.DEFAULT.build(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA, context)
                    .asMessages();
            int bytes = prompt.stream().mapToInt(m -> utf8(m.getContent())).sum();
            assertTrue(bytes <= 12_000);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void budgetUsesTheOverriddenPrompt() {
        List<Ep> episodes = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            episodes.add(new Ep(repeat('x', 4_000), i, i));
        }

        SagaNode plainResult;
        try (GraphitiFixture.Env plain = create(new ScriptedLlmClient(UPDATED_SUMMARY))) {
            plain.graphiti.setSagaSummaryPromptByteBudget(25_000);
            SagaNode plainSaga = sagaWithEpisodes(plain.driver, newGroup(), episodes);
            plainResult = await(plain.graphiti.summarizeSaga(plainSaga.getUuid()));
        }

        Map<String, ChatPromptBuilder> overrides = new LinkedHashMap<>();
        overrides.put(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA, context -> new ChatPrompt(repeat('P', 14_000),
                String.join("\n---\n", (List<String>) context.get("episodes"))));
        PromptLibrary library = PromptLibrary.create(overrides);
        ScriptedLlmClient routedLlm = new ScriptedLlmClient(UPDATED_SUMMARY);
        try (GraphitiFixture.Env routed = create(GraphitiFixture.builder(routedLlm, null, null, null)
                .promptLibrary(library))) {
            routed.graphiti.setSagaSummaryPromptByteBudget(25_000);
            SagaNode routedSaga = sagaWithEpisodes(routed.driver, newGroup(), episodes);
            SagaNode routedResult = await(routed.graphiti.summarizeSaga(routedSaga.getUuid()));

            assertTrue(routedResult.getSummaryEpisodesSelected() < plainResult.getSummaryEpisodesSelected());
            assertTrue(routedLlm.snapshot().get(0).messages.get(0).getContent().startsWith(repeat('P', 100)));
        }
    }

    @Test
    void noNewEpisodesSkipsTheLlm() {
        ScriptedLlmClient llm = new ScriptedLlmClient(UPDATED_SUMMARY);
        try (GraphitiFixture.Env env = create(llm)) {
            SagaNode stored = sagaWithEpisodes(env.driver, newGroup(), list());

            SagaNode saga = await(env.graphiti.summarizeSaga(stored.getUuid()));

            assertTrue(llm.snapshot().isEmpty());
            assertEquals(0, saga.getSummaryEpisodesFetched());
        }
    }

    @Test
    void missingSagaThrows() {
        try (GraphitiFixture.Env env = create()) {
            failure(NodeNotFoundException.class, env.graphiti.summarizeSaga("missing"));
        }
    }
}
