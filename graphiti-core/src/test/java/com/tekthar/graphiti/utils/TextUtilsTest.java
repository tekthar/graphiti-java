// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/test_text_utils.py and tests/utils/test_concatenate_episodes.py (Graphiti v0.31.2), by way of
// graphiti-net.

package com.tekthar.graphiti.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TextUtilsTest {
    @Test
    void truncateAtSentenceShortText() {
        assertEquals("This is a short sentence.", TextUtils.truncateAtSentence("This is a short sentence.", 100));
    }

    @Test
    void truncateAtSentenceEmpty() {
        assertEquals("", TextUtils.truncateAtSentence("", 100));
    }

    @Test
    void truncateAtSentenceExactLength() {
        String text = "A".repeat(100);
        assertEquals(text, TextUtils.truncateAtSentence(text, 100));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "First sentence. Second sentence. Third sentence. Fourth sentence.|40|First sentence. Second sentence.",
        "What is this? This is a test. More text here.|30|What is this? This is a test.",
        "Hello world! This is exciting. And more text.|30|Hello world! This is exciting.",
        "A. B. C. D. E. F. G. H.|10|A. B. C.",
        "First sentence.   Second sentence.|20|First sentence.",
    })
    void truncateAtSentenceBoundary(String text, int maxChars, String expected) {
        String result = TextUtils.truncateAtSentence(text, maxChars);
        assertEquals(expected, result);
        assertTrue(result.length() <= maxChars + 2);
    }

    @Test
    void truncateAtSentenceNoBoundary() {
        String result = TextUtils.truncateAtSentence(
                "This is a very long sentence without any punctuation marks near the beginning", 30);
        assertTrue(result.length() <= 30);
        assertTrue(result.startsWith("This is a very long sentence"));
    }

    @Test
    void constants() {
        assertEquals(1000, TextUtils.MAX_SUMMARY_CHARS);
        assertEquals(4000, TextUtils.SAGA_SUMMARY_MAX_CHARS);
    }

    @Test
    void truncateAtSentenceRealisticSummary() {
        String text = "John is a software engineer who works at a tech company in San Francisco. "
                + "He has been programming for over 10 years and specializes in Python and distributed systems. "
                + "John enjoys hiking on weekends and is learning to play guitar. "
                + "He graduated from MIT with a degree in computer science.";
        String result = TextUtils.truncateAtSentence(text, TextUtils.MAX_SUMMARY_CHARS);
        assertTrue(result.length() <= TextUtils.MAX_SUMMARY_CHARS);
        assertTrue(result.endsWith("."));
        assertTrue(result.contains("John is a software engineer"));
    }

    @Test
    void truncateUtf8ToBytesPreservesCharacters() {
        String result = TextUtils.truncateUtf8ToBytes("é".repeat(10), 7);
        assertTrue(result.getBytes(StandardCharsets.UTF_8).length <= 7);
        assertEquals("é".repeat(3), result);
    }

    @Test
    void truncateUtf8ToBytesEmptyOnNonPositiveBudget() {
        assertEquals("", TextUtils.truncateUtf8ToBytes("abc", 0));
        assertEquals("", TextUtils.truncateUtf8ToBytes("abc", -1));
    }

    private static EpisodicNode episode(String content, OffsetDateTime validAt, String uuid) {
        EpisodicNode node = new EpisodicNode("episode", "group", EpisodeType.MESSAGE, "test", content,
                validAt != null ? validAt : OffsetDateTime.of(2025, 1, 1, 12, 0, 0, 0, ZoneOffset.UTC));
        node.setUuid(uuid != null ? uuid : UUID.randomUUID().toString());
        return node;
    }

    private static EpisodicNode episode(String content) {
        return episode(content, null, null);
    }

    private static OffsetDateTime at(int hour, int minute) {
        return OffsetDateTime.of(2025, 1, 1, hour, minute, 0, 0, ZoneOffset.UTC);
    }

    @Test
    void concatenateSingleEpisodeReturnsContentAsIs() {
        assertEquals("Hello world", TextUtils.concatenateEpisodes(List.of(episode("Hello world"))));
        assertFalse(TextUtils.concatenateEpisodes(List.of(episode("No header please"))).contains("[Episode"));
    }

    @Test
    void concatenateMultipleEpisodesAddsHeadersWithTimestamps() {
        String result = TextUtils.concatenateEpisodes(List.of(episode("First", at(10, 0), null),
                episode("Second", at(10, 5), null), episode("Third", at(10, 10), null)));
        assertTrue(result.contains("[Episode 0] (timestamp: 2025-01-01T10:00:00+00:00)\nFirst"));
        assertTrue(result.contains("[Episode 1] (timestamp: 2025-01-01T10:05:00+00:00)\nSecond"));
        assertTrue(result.contains("[Episode 2] (timestamp: 2025-01-01T10:10:00+00:00)\nThird"));
    }

    @Test
    void concatenateMultipleEpisodesSeparatedByBlankLine() {
        OffsetDateTime ts = OffsetDateTime.of(2025, 6, 15, 8, 0, 0, 0, ZoneOffset.UTC);
        assertEquals("[Episode 0] (timestamp: 2025-06-15T08:00:00+00:00)\nA\n\n"
                + "[Episode 1] (timestamp: 2025-06-15T08:00:00+00:00)\nB",
                TextUtils.concatenateEpisodes(List.of(episode("A", ts, null), episode("B", ts, null))));
    }

    @Test
    void concatenateTimelineNumbersExtractionTargetsAndMarksContextTurns() {
        EpisodicNode a = episode("user says hi", at(10, 0), "a");
        EpisodicNode b = episode("assistant replies", at(10, 1), "b");
        EpisodicNode c = episode("user follows up", at(10, 2), "c");

        String result = TextUtils.concatenateTimeline(List.of(a, c), List.of(a, b, c));

        int episode0 = result.indexOf("[Episode 0] (timestamp: 2025-01-01T10:00:00+00:00)");
        int context = result.indexOf("[CONTEXT EPISODE] (timestamp: 2025-01-01T10:01:00+00:00)");
        int episode1 = result.indexOf("[Episode 1] (timestamp: 2025-01-01T10:02:00+00:00)");
        assertTrue(episode0 >= 0 && episode0 < context && context < episode1);
        assertTrue(result.contains("assistant replies"));
    }
}
