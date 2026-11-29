// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/llm_client/test_token_tracker.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class TokenUsageTrackerTest {
    @Test
    void totalTokensSumsInputAndOutput() {
        assertEquals(150, new TokenUsage(100, 50).getTotalTokens());
    }

    @Test
    void zeroUsageHasZeroTotals() {
        TokenUsage usage = new TokenUsage(0, 0);
        assertEquals(0, usage.getInputTokens());
        assertEquals(0, usage.getOutputTokens());
        assertEquals(0, usage.getTotalTokens());
    }

    @Test
    void promptTotalTokensSumsInputAndOutput() {
        assertEquals(1500, new PromptTokenUsage("test", 5, 1000, 500).getTotalTokens());
    }

    @Test
    void averageInputTokens() {
        assertEquals(250.0, new PromptTokenUsage("test", 4, 1000, 500).getAvgInputTokens());
    }

    @Test
    void averageOutputTokens() {
        assertEquals(125.0, new PromptTokenUsage("test", 4, 1000, 500).getAvgOutputTokens());
    }

    @Test
    void averagesAreZeroWithNoCalls() {
        PromptTokenUsage usage = new PromptTokenUsage("test", 0, 0, 0);
        assertEquals(0, usage.getAvgInputTokens());
        assertEquals(0, usage.getAvgOutputTokens());
    }

    @Test
    void recordsANewPrompt() {
        TokenUsageTracker tracker = new TokenUsageTracker();
        tracker.record("extract_nodes", 100, 50);

        Map<String, PromptTokenUsage> usage = tracker.getUsage();
        assertTrue(usage.containsKey("extract_nodes"));
        assertEquals(1, usage.get("extract_nodes").getCallCount());
        assertEquals(100, usage.get("extract_nodes").getTotalInputTokens());
        assertEquals(50, usage.get("extract_nodes").getTotalOutputTokens());
    }

    @Test
    void accumulatesCallsToTheSamePrompt() {
        TokenUsageTracker tracker = new TokenUsageTracker();
        tracker.record("extract_nodes", 100, 50);
        tracker.record("extract_nodes", 200, 100);

        PromptTokenUsage usage = tracker.getUsage().get("extract_nodes");
        assertEquals(2, usage.getCallCount());
        assertEquals(300, usage.getTotalInputTokens());
        assertEquals(150, usage.getTotalOutputTokens());
    }

    @Test
    void recordsANullPromptNameAsUnknown() {
        TokenUsageTracker tracker = new TokenUsageTracker();
        tracker.record(null, 100, 50);

        Map<String, PromptTokenUsage> usage = tracker.getUsage();
        assertTrue(usage.containsKey("unknown"));
        assertEquals(1, usage.get("unknown").getCallCount());
    }

    @Test
    void recordsMultiplePrompts() {
        TokenUsageTracker tracker = new TokenUsageTracker();
        tracker.record("extract_nodes", 100, 50);
        tracker.record("dedupe_nodes", 200, 100);
        tracker.record("extract_edges", 150, 75);

        Map<String, PromptTokenUsage> usage = tracker.getUsage();
        assertEquals(3, usage.size());
        assertTrue(usage.keySet().containsAll(Arrays.asList("extract_nodes", "dedupe_nodes", "extract_edges")));
    }

    @Test
    void getUsageReturnsASnapshot() {
        TokenUsageTracker tracker = new TokenUsageTracker();
        tracker.record("test", 100, 50);

        Map<String, PromptTokenUsage> first = tracker.getUsage();
        tracker.record("test", 1, 1);

        assertEquals(100, first.get("test").getTotalInputTokens());
        assertEquals(101, tracker.getUsage().get("test").getTotalInputTokens());
        assertThrows(UnsupportedOperationException.class, () -> first.clear());
    }

    @Test
    void totalsAcrossPrompts() {
        TokenUsageTracker tracker = new TokenUsageTracker();
        tracker.record("extract_nodes", 100, 50);
        tracker.record("dedupe_nodes", 200, 100);
        tracker.record("extract_edges", 150, 75);

        TokenUsage total = tracker.getTotalUsage();
        assertEquals(450, total.getInputTokens());
        assertEquals(225, total.getOutputTokens());
        assertEquals(675, total.getTotalTokens());
    }

    @Test
    void totalsAreZeroWhenEmpty() {
        TokenUsage total = new TokenUsageTracker().getTotalUsage();
        assertEquals(0, total.getInputTokens());
        assertEquals(0, total.getOutputTokens());
    }

    @Test
    void resetClearsUsage() {
        TokenUsageTracker tracker = new TokenUsageTracker();
        tracker.record("extract_nodes", 100, 50);
        tracker.record("dedupe_nodes", 200, 100);

        tracker.reset();

        assertTrue(tracker.getUsage().isEmpty());
        assertEquals(0, tracker.getTotalUsage().getTotalTokens());
    }

    @Test
    void isSafeAcrossThreads() throws Exception {
        TokenUsageTracker tracker = new TokenUsageTracker();
        int threads = 10;
        int callsPerThread = 100;
        runInParallel(threads, id -> {
            for (int i = 0; i < callsPerThread; i++) {
                tracker.record("prompt_" + id, 10, 5);
            }
        });

        assertEquals(threads, tracker.getUsage().size());
        TokenUsage total = tracker.getTotalUsage();
        assertEquals(threads * callsPerThread * 10, total.getInputTokens());
        assertEquals(threads * callsPerThread * 5, total.getOutputTokens());
    }

    @Test
    void isSafeAcrossThreadsOnOnePrompt() throws Exception {
        TokenUsageTracker tracker = new TokenUsageTracker();
        int threads = 10;
        int callsPerThread = 100;
        runInParallel(threads, id -> {
            for (int i = 0; i < callsPerThread; i++) {
                tracker.record("shared_prompt", 10, 5);
            }
        });

        PromptTokenUsage usage = tracker.getUsage().get("shared_prompt");
        assertEquals(threads * callsPerThread, usage.getCallCount());
        assertEquals(threads * callsPerThread * 10, usage.getTotalInputTokens());
        assertEquals(threads * callsPerThread * 5, usage.getTotalOutputTokens());
    }

    // Not in upstream: print_summary has no test there.
    @Test
    void formatSummaryListsPromptsAndTotals() {
        TokenUsageTracker tracker = new TokenUsageTracker();
        assertEquals("No token usage recorded.", tracker.formatSummary());

        tracker.record("small", 10, 5);
        tracker.record("large", 2000, 1000);

        List<String> lines = Arrays.asList(tracker.formatSummary().split("\n"));
        int large = indexOfPrefix(lines, "large ");
        int small = indexOfPrefix(lines, "small ");
        assertTrue(large >= 0 && large < small, "rows are sorted by total tokens, most first");
        assertTrue(lines.get(large).contains("2,000"));
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("TOTAL") && l.contains("3,015")));
    }

    private static int indexOfPrefix(List<String> lines, String prefix) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }

    private interface Body {
        void run(int id);
    }

    private static void runInParallel(int threads, Body body) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int id = t;
                futures.add(executor.submit(() -> body.run(id)));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            executor.shutdown();
        }
    }
}
