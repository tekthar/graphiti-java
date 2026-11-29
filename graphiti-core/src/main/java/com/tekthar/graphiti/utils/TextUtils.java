// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/text_utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.utils;

import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.PythonText;
import com.tekthar.graphiti.prompts.Snippets;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Text helpers used by the pipeline. */
public final class TextUtils {
    /** Upstream {@code MAX_SUMMARY_CHARS}: the cap on entity and community summaries. */
    public static final int MAX_SUMMARY_CHARS = Snippets.MAX_SUMMARY_CHARS;

    /** Upstream {@code SAGA_SUMMARY_MAX_CHARS}. */
    public static final int SAGA_SUMMARY_MAX_CHARS = 4000;

    // Python's \s on str also matches U+001C to U+001F.
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?](?:[" + PythonText.WHITESPACE_CLASS + "]|\\z)");

    private TextUtils() {
    }

    /** Cuts text to at most {@code maxBytes} UTF-8 bytes without splitting a character. */
    public static String truncateUtf8ToBytes(String text, int maxBytes) {
        Objects.requireNonNull(text, "text");
        if (maxBytes <= 0) {
            return "";
        }
        byte[] encoded = text.getBytes(StandardCharsets.UTF_8);
        if (encoded.length <= maxBytes) {
            return text;
        }
        // Back off to a character boundary: continuation bytes are 10xxxxxx.
        int end = maxBytes;
        while (end > 0 && (encoded[end] & 0xC0) == 0x80) {
            end--;
        }
        return new String(encoded, 0, end, StandardCharsets.UTF_8);
    }

    /**
     * Cuts text to about {@code maxChars} characters, at the last sentence end ({@code .}, {@code !} or {@code ?}
     * followed by whitespace or the end) before the limit, or at the limit if there is none.
     */
    public static String truncateAtSentence(String text, int maxChars) {
        if (text == null || text.isEmpty() || PythonText.codePointLength(text) <= maxChars) {
            return text;
        }
        String truncated = PythonText.sliceTo(text, maxChars);
        Matcher matcher = SENTENCE_END.matcher(truncated);
        int lastEnd = -1;
        while (matcher.find()) {
            lastEnd = matcher.end();
        }
        if (lastEnd >= 0) {
            return PythonText.rstrip(text.substring(0, lastEnd));
        }
        return PythonText.rstrip(truncated);
    }

    /**
     * Joins episode contents. One episode returns its content unchanged; several get {@code [Episode N]} headers with
     * their timestamps.
     */
    public static String concatenateEpisodes(List<EpisodicNode> episodes) {
        Objects.requireNonNull(episodes, "episodes");
        if (episodes.size() == 1) {
            return episodes.get(0).getContent();
        }
        List<String> parts = new ArrayList<>(episodes.size());
        for (int i = 0; i < episodes.size(); i++) {
            EpisodicNode ep = episodes.get(i);
            parts.add("[Episode " + i + "] (timestamp: " + PythonText.isoFormat(ep.getValidAt()) + ")\n"
                    + ep.getContent());
        }
        return String.join("\n\n", parts);
    }

    /**
     * Renders {@code timeline} in order, numbering members of {@code episodes} by their index there and marking the
     * rest as context.
     */
    public static String concatenateTimeline(List<EpisodicNode> episodes, List<EpisodicNode> timeline) {
        Objects.requireNonNull(episodes, "episodes");
        Objects.requireNonNull(timeline, "timeline");
        Map<String, Integer> indexByUuid = new HashMap<>();
        for (int i = 0; i < episodes.size(); i++) {
            indexByUuid.put(episodes.get(i).getUuid(), i);
        }
        List<String> parts = new ArrayList<>(timeline.size());
        for (EpisodicNode ep : timeline) {
            String timestamp = PythonText.isoFormat(ep.getValidAt());
            Integer idx = indexByUuid.get(ep.getUuid());
            String header = idx != null
                    ? "[Episode " + idx + "] (timestamp: " + timestamp + ")"
                    : "[CONTEXT EPISODE] (timestamp: " + timestamp + ")";
            parts.add(header + "\n" + ep.getContent());
        }
        return String.join("\n\n", parts);
    }
}
