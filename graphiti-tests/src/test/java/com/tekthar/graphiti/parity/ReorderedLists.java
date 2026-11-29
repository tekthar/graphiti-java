// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Parity.Tests/ReorderedLists.cs (no upstream counterpart).

package com.tekthar.graphiti.parity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Matches a prompt to a recorded one when the only difference is the order of an indexed candidate list, and
 * translates the recorded answer's indexes to the port's order.
 *
 * <p>Candidate lists come from search, and their order depends on keyword ranking, which differs between Lucene
 * (upstream on Neo4j) and graphiti-java's drivers, and even between upstream runs (Lucene's statistics count deleted
 * documents until segments merge). Replaying through a reordering checks the pipeline's logic separately from ranking;
 * ranking is compared separately through search results.
 */
final class ReorderedLists {
    /** Prompts whose answers refer to candidates by index, and the answer fields holding those indexes. */
    private static final Map<String, List<String>> INDEXED_ANSWERS = Collections.singletonMap(
            "dedupe_edges.resolve_edge", Collections.unmodifiableList(
                    java.util.Arrays.asList("duplicate_facts", "contradicted_facts")));

    private static final String FACT = "(?:'(?:[^'\\\\]|\\\\.)*'|\"(?:[^\"\\\\]|\\\\.)*\")";

    private static final Pattern FACT_LIST = Pattern.compile(
            "\\[(?:\\{'idx': \\d+, 'fact': " + FACT + "\\}(?:, )?)+\\]");

    private static final Pattern FACT_ENTRY = Pattern.compile(
            "\\{'idx': (?<idx>\\d+), 'fact': (?<fact>" + FACT + ")\\}");

    private ReorderedLists() {
    }

    /** The prompt with each indexed entry's number replaced by a placeholder, entries sorted by content. */
    static String canonical(String content) {
        Matcher lists = FACT_LIST.matcher(content);
        StringBuffer out = new StringBuffer();
        while (lists.find()) {
            List<String> entries = new ArrayList<>();
            Matcher entry = FACT_ENTRY.matcher(lists.group());
            while (entry.find()) {
                entries.add(entry.group("fact"));
            }
            Collections.sort(entries);
            StringBuilder replacement = new StringBuilder("[");
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) {
                    replacement.append(", ");
                }
                replacement.append("{'idx': #, 'fact': ").append(entries.get(i)).append('}');
            }
            replacement.append(']');
            lists.appendReplacement(out, Matcher.quoteReplacement(replacement.toString()));
        }
        lists.appendTail(out);
        return out.toString();
    }

    /**
     * Finds the recorded call that matches {@code portUser} up to list order and returns its answer with the indexes
     * translated, or {@code null}.
     */
    static JsonNode tryReplay(String promptName, String portSystem, String portUser,
            Iterable<Recording.RecordedCall> calls) {
        if (promptName == null || !INDEXED_ANSWERS.containsKey(promptName)) {
            return null;
        }
        List<String> fields = INDEXED_ANSWERS.get(promptName);

        String canonical = canonical(portUser);
        for (Recording.RecordedCall call : calls) {
            if (!promptName.equals(call.promptName)) {
                continue;
            }
            if (!call.system().equals(portSystem) || !canonical(call.user()).equals(canonical)) {
                continue;
            }

            // Recorded index -> port index, pairing equal facts in order of appearance.
            Map<String, Deque<Integer>> portByFact = new HashMap<>();
            Matcher port = FACT_ENTRY.matcher(portUser);
            while (port.find()) {
                portByFact.computeIfAbsent(port.group("fact"), k -> new ArrayDeque<>())
                        .add(Integer.parseInt(port.group("idx")));
            }

            Map<Integer, Integer> map = new HashMap<>();
            Matcher recorded = FACT_ENTRY.matcher(call.user());
            while (recorded.find()) {
                map.put(Integer.parseInt(recorded.group("idx")), portByFact.get(recorded.group("fact")).poll());
            }

            ObjectNode answer = (ObjectNode) call.response.deepCopy();
            for (String field : fields) {
                JsonNode indexes = answer.get(field);
                if (indexes instanceof ArrayNode) {
                    ArrayNode translated = answer.arrayNode();
                    for (JsonNode i : indexes) {
                        translated.add(map.getOrDefault(i.asInt(), i.asInt()));
                    }
                    answer.set(field, translated);
                }
            }
            return answer;
        }
        return null;
    }
}
