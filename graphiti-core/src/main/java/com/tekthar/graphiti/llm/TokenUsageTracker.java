// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/token_tracker.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Thread-safe tracker of LLM token usage per prompt. */
public final class TokenUsageTracker {
    /** The key used when a call has no prompt name. */
    public static final String UNKNOWN_PROMPT_NAME = "unknown";

    private final Object lock = new Object();
    private final Map<String, PromptTokenUsage> usage = new HashMap<>();

    /** Records one call's token usage. */
    public void record(String promptName, long inputTokens, long outputTokens) {
        String key = promptName == null || promptName.isEmpty() ? UNKNOWN_PROMPT_NAME : promptName;
        synchronized (lock) {
            PromptTokenUsage current = usage.getOrDefault(key, new PromptTokenUsage(key, 0, 0, 0));
            usage.put(key, new PromptTokenUsage(key, current.getCallCount() + 1,
                    current.getTotalInputTokens() + inputTokens, current.getTotalOutputTokens() + outputTokens));
        }
    }

    /** A snapshot of usage per prompt. */
    public Map<String, PromptTokenUsage> getUsage() {
        synchronized (lock) {
            return Collections.unmodifiableMap(new HashMap<>(usage));
        }
    }

    /** Total usage across all prompts. */
    public TokenUsage getTotalUsage() {
        synchronized (lock) {
            long in = 0;
            long out = 0;
            for (PromptTokenUsage u : usage.values()) {
                in += u.getTotalInputTokens();
                out += u.getTotalOutputTokens();
            }
            return new TokenUsage(in, out);
        }
    }

    /** Clears all recorded usage. */
    public void reset() {
        synchronized (lock) {
            usage.clear();
        }
    }

    /** {@link #formatSummary(TokenUsageSortBy)} sorted by total tokens. */
    public String formatSummary() {
        return formatSummary(TokenUsageSortBy.TOTAL_TOKENS);
    }

    /**
     * A text table of usage per prompt, with totals. Upstream prints this ({@code print_summary}); a library should
     * not write to the console, so this returns the text for the caller to log or print.
     */
    public String formatSummary(TokenUsageSortBy sortBy) {
        Map<String, PromptTokenUsage> snapshot = getUsage();
        if (snapshot.isEmpty()) {
            return "No token usage recorded.";
        }
        List<PromptTokenUsage> rows = new ArrayList<>(snapshot.values());
        Comparator<PromptTokenUsage> order;
        switch (sortBy) {
            case INPUT_TOKENS:
                order = Comparator.comparingLong(PromptTokenUsage::getTotalInputTokens).reversed();
                break;
            case OUTPUT_TOKENS:
                order = Comparator.comparingLong(PromptTokenUsage::getTotalOutputTokens).reversed();
                break;
            case CALL_COUNT:
                order = Comparator.comparingLong(PromptTokenUsage::getCallCount).reversed();
                break;
            case PROMPT_NAME:
                order = Comparator.comparing(PromptTokenUsage::getPromptName);
                break;
            default:
                order = Comparator.comparingLong(PromptTokenUsage::getTotalTokens).reversed();
                break;
        }
        rows.sort(order);
        String nl = "\n";
        String rule = "=".repeat(100);
        String thin = "-".repeat(100);
        StringBuilder sb = new StringBuilder();
        sb.append(nl).append(rule).append(nl).append("TOKEN USAGE SUMMARY").append(nl).append(rule).append(nl);
        sb.append(String.format(Locale.US, "%-45s %8s %12s %12s %12s %10s %10s", "Prompt Type", "Calls", "Input",
                "Output", "Total", "Avg In", "Avg Out")).append(nl);
        sb.append(thin).append(nl);
        long calls = 0;
        for (PromptTokenUsage u : rows) {
            calls += u.getCallCount();
            sb.append(String.format(Locale.US, "%-45s %8d %,12d %,12d %,12d %,10.1f %,10.1f", u.getPromptName(),
                    u.getCallCount(), u.getTotalInputTokens(), u.getTotalOutputTokens(), u.getTotalTokens(),
                    u.getAvgInputTokens(), u.getAvgOutputTokens())).append(nl);
        }
        TokenUsage total = getTotalUsage();
        sb.append(thin).append(nl);
        sb.append(String.format(Locale.US, "%-45s %8d %,12d %,12d %,12d", "TOTAL", calls, total.getInputTokens(),
                total.getOutputTokens(), total.getTotalTokens())).append(nl);
        sb.append(rule).append(nl);
        return sb.toString();
    }
}
