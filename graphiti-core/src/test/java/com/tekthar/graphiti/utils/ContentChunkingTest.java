// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/test_content_chunking.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.models.EpisodeType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

// The threshold tests change process-wide settings, as upstream's monkeypatch does; JUnit runs them one at a time.
class ContentChunkingTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static String dumps(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode parse(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    private static void withSettings(Double density, Integer minTokens, Runnable body) {
        double oldDensity = ContentChunking.getChunkDensityThreshold();
        int oldMin = ContentChunking.getChunkMinTokens();
        try {
            if (density != null) {
                ContentChunking.setChunkDensityThreshold(density);
            }
            if (minTokens != null) {
                ContentChunking.setChunkMinTokens(minTokens);
            }
            body.run();
        } finally {
            ContentChunking.setChunkDensityThreshold(oldDensity);
            ContentChunking.setChunkMinTokens(oldMin);
        }
    }

    private static <T> Set<List<Integer>> coveredPairs(List<ContentChunking.CoveringChunk<T>> result) {
        Set<List<Integer>> covered = new HashSet<>();
        for (ContentChunking.CoveringChunk<T> chunk : result) {
            List<Integer> indices = chunk.getIndices();
            for (int i = 0; i < indices.size(); i++) {
                for (int j = i + 1; j < indices.size(); j++) {
                    covered.add(List.of(Math.min(indices.get(i), indices.get(j)),
                            Math.max(indices.get(i), indices.get(j))));
                }
            }
        }
        return covered;
    }

    private static Set<List<Integer>> allPairs(int n) {
        Set<List<Integer>> pairs = new HashSet<>();
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                pairs.add(List.of(i, j));
            }
        }
        return pairs;
    }

    private static List<Integer> range(int n) {
        return IntStream.range(0, n).boxed().collect(Collectors.toList());
    }

    // TestEstimateTokens

    @Test
    void estimateTokensUsesFourCharsPerToken() {
        assertEquals(0, ContentChunking.estimateTokens(""));
        assertEquals(1, ContentChunking.estimateTokens("abcd"));
        assertEquals(2, ContentChunking.estimateTokens("abcdefgh"));
        assertEquals(100, ContentChunking.estimateTokens("a".repeat(400)));
        assertEquals(10, ContentChunking.estimateTokens("x".repeat(ContentChunking.CHARS_PER_TOKEN * 10)));
    }

    // TestChunkJsonArray

    @Test
    void smallArrayIsNotChunked() {
        String content = "[{\"name\": \"Alice\"}, {\"name\": \"Bob\"}]";
        assertEquals(List.of(content), ContentChunking.chunkJsonContent(content, 1000, null));
    }

    @Test
    void emptyArrayAndObject() {
        assertEquals(List.of("[]"), ContentChunking.chunkJsonContent("[]", 100, null));
        assertEquals(List.of("{}"), ContentChunking.chunkJsonContent("{}", 100, null));
    }

    @Test
    void arraySplitsAtElementBoundaries() {
        List<Object> data = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            data.add(map("id", i, "data", "x".repeat(100)));
        }
        List<String> chunks = ContentChunking.chunkJsonContent(dumps(data), 100, 20);
        assertTrue(chunks.size() > 1);
        for (String chunk : chunks) {
            JsonNode parsed = parse(chunk);
            assertTrue(parsed.isArray());
            for (JsonNode item : parsed) {
                assertNotNull(item.get("id"));
                assertNotNull(item.get("data"));
            }
        }
    }

    @Test
    void arrayPreservesAllElements() {
        List<Object> data = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            data.add(map("id", i));
        }
        List<String> chunks = ContentChunking.chunkJsonContent(dumps(data), 50, 10);
        Set<Integer> seen = new HashSet<>();
        for (String chunk : chunks) {
            parse(chunk).forEach(item -> seen.add(item.get("id").intValue()));
        }
        assertEquals(new HashSet<>(range(10)), seen);
    }

    @Test
    void chunksUsePythonJsonDumpsFormat() {
        List<Object> data = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            data.add(map("id", i));
        }
        List<String> chunks = ContentChunking.chunkJsonContent(dumps(data), 10, 1);
        assertTrue(chunks.get(0).startsWith("[{\"id\": 0}, "), chunks.get(0));
    }

    // TestChunkJsonObject

    @Test
    void objectSplitsAtKeyBoundariesAndKeepsEveryKey() {
        Map<String, Object> data = new LinkedHashMap<>();
        for (int i = 0; i < 20; i++) {
            data.put("key_" + i, "x".repeat(100));
        }
        List<String> chunks = ContentChunking.chunkJsonContent(dumps(data), 100, 20);
        assertTrue(chunks.size() > 1);
        for (String chunk : chunks) {
            JsonNode parsed = parse(chunk);
            assertTrue(parsed.isObject());
            parsed.fieldNames().forEachRemaining(key -> assertTrue(key.startsWith("key_")));
        }

        Map<String, Object> small = new LinkedHashMap<>();
        for (int i = 0; i < 10; i++) {
            small.put("key_" + i, "value_" + i);
        }
        Set<String> keys = new HashSet<>();
        for (String chunk : ContentChunking.chunkJsonContent(dumps(small), 50, 10)) {
            parse(chunk).fieldNames().forEachRemaining(keys::add);
        }
        assertEquals(small.keySet(), keys);
    }

    @Test
    void smallObjectIsNotChunked() {
        String content = "{\"name\": \"Alice\", \"age\": 30}";
        assertEquals(List.of(content), ContentChunking.chunkJsonContent(content, 1000, null));
    }

    // TestChunkJsonInvalid

    @Test
    void invalidJsonFallsBackToText() {
        List<String> chunks = ContentChunking.chunkJsonContent("not valid json {", 1000, null);
        assertTrue(chunks.get(0).contains("not valid json {"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"string\"", "123", "true", "null"})
    void scalarJsonIsReturnedAsIs(String scalar) {
        assertEquals(List.of(scalar), ContentChunking.chunkJsonContent(scalar, 1000, null));
    }

    // TestChunkTextContent

    @Test
    void smallTextIsNotChunked() {
        assertEquals(List.of("This is a short text."),
                ContentChunking.chunkTextContent("This is a short text.", 1000, null));
    }

    @Test
    void textSplitsAtParagraphs() {
        String text = String.join("\n\n", "Paragraph one.", "Paragraph two.", "Paragraph three.");
        for (String chunk : ContentChunking.chunkTextContent(text, 10, 5)) {
            assertFalse(chunk.endsWith(" "));
        }
    }

    @Test
    void longParagraphSplitsAtSentences() {
        String paragraph = IntStream.range(0, 20).mapToObj(i -> "This is sentence number " + i + ".")
                .collect(Collectors.joining(" "));
        assertTrue(ContentChunking.chunkTextContent(paragraph, 50, 10).size() > 1);
    }

    @Test
    void textChunksKeepEveryWord() {
        String text = "Alpha beta gamma delta epsilon zeta eta theta.";
        List<String> chunks = ContentChunking.chunkTextContent(text, 10, 2);
        Set<String> all = new HashSet<>(Arrays.asList(text.replace(".", "").split(" ")));
        Set<String> found = new HashSet<>();
        for (String chunk : chunks) {
            found.addAll(Arrays.asList(chunk.replace(".", "").split(" ")));
        }
        assertTrue(all.containsAll(found));
    }

    @Test
    void textOverlapSharesWordsBetweenChunks() {
        String text = IntStream.range(0, 10).mapToObj(i -> "Paragraph " + i + " with some content here.")
                .collect(Collectors.joining("\n\n"));
        List<String> chunks = ContentChunking.chunkTextContent(text, 50, 20);
        for (int i = 0; i < chunks.size() - 1; i++) {
            Set<String> words = new HashSet<>(Arrays.asList(chunks.get(i).split("\\s+")));
            words.retainAll(Arrays.asList(chunks.get(i + 1).split("\\s+")));
            assertFalse(words.isEmpty());
        }
    }

    // TestChunkMessageContent

    @Test
    void smallConversationIsNotChunked() {
        String content = "Alice: Hello!\nBob: Hi there!";
        assertEquals(List.of(content), ContentChunking.chunkMessageContent(content, 1000, null));
    }

    @Test
    void speakerMessagesStayWhole() {
        String content = IntStream.range(0, 10).mapToObj(i -> "Speaker" + i + ": This is message number " + i + ".")
                .collect(Collectors.joining("\n"));
        List<String> chunks = ContentChunking.chunkMessageContent(content, 50, 10);
        assertTrue(chunks.size() > 1);
        for (String chunk : chunks) {
            for (String line : chunk.split("\n")) {
                if (!line.trim().isEmpty()) {
                    assertTrue(line.contains(":"), line);
                }
            }
        }
    }

    @Test
    void jsonMessageArraySplitsAtMessages() {
        List<Object> messages = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            messages.add(map("role", "user", "content", "Message " + i));
        }
        for (String chunk : ContentChunking.chunkMessageContent(dumps(messages), 50, 10)) {
            for (JsonNode message : parse(chunk)) {
                assertNotNull(message.get("role"));
                assertNotNull(message.get("content"));
            }
        }
    }

    // TestEdgeCases

    @Test
    void edgeCases() {
        assertFalse(ContentChunking.chunkJsonContent(dumps(List.of(map("content", "x".repeat(10000)))), 100, 10)
                .isEmpty());
        assertEquals(List.of(""), ContentChunking.chunkTextContent("", 100, null));
        assertEquals(List.of(""), ContentChunking.chunkMessageContent("", 100, null));
        assertFalse(ContentChunking.chunkTextContent("   \n\n   ", 100, null).isEmpty());
    }

    // TestShouldChunk

    @Test
    void emptyContentNeverChunks() {
        assertFalse(ContentChunking.shouldChunk("", EpisodeType.TEXT));
        assertFalse(ContentChunking.shouldChunk("", EpisodeType.JSON));
    }

    @Test
    void shortContentNeverChunks() {
        withSettings(0.001, 1000, () -> {
            List<Object> dense = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                dense.add(map("name", "Entity" + i));
            }
            assertFalse(ContentChunking.shouldChunk(dumps(dense), EpisodeType.JSON));
        });
    }

    @Test
    void largeDenseJsonChunks() {
        withSettings(0.01, 500, () -> {
            List<Object> dense = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                dense.add(map("name", "Entity" + i, "desc", "x".repeat(20)));
            }
            assertTrue(ContentChunking.shouldChunk(dumps(dense), EpisodeType.JSON));
        });
    }

    @Test
    void lowDensityTextAndJsonDoNotChunk() {
        withSettings(0.05, 100, () -> {
            String prose = "the quick brown fox jumps over the lazy dog. ".repeat(50);
            assertFalse(ContentChunking.shouldChunk(prose, EpisodeType.TEXT));
            String sparse = dumps(List.of(map("content", "x".repeat(1000)), map("content", "y".repeat(1000))));
            assertFalse(ContentChunking.shouldChunk(sparse, EpisodeType.JSON));
        });
    }

    // TestJsonDensityEstimation

    @Test
    void jsonDensity() {
        withSettings(0.01, null, () -> {
            List<Object> items = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                items.add(map("id", i));
            }
            String dense = dumps(items);
            assertTrue(ContentChunking.jsonLikelyDense(dense, ContentChunking.estimateTokens(dense)));
            Map<String, Object> keyed = new LinkedHashMap<>();
            for (int i = 0; i < 50; i++) {
                keyed.put("key_" + i, "value_" + i);
            }
            String keys = dumps(keyed);
            assertTrue(ContentChunking.jsonLikelyDense(keys, ContentChunking.estimateTokens(keys)));
        });
        withSettings(0.05, null, () -> {
            String sparse = dumps(List.of(map("content", "x".repeat(1000)), map("content", "y".repeat(1000))));
            assertFalse(ContentChunking.jsonLikelyDense(sparse, ContentChunking.estimateTokens(sparse)));
        });
    }

    @Test
    void countJsonKeysRespectsDepth() {
        JsonNode data = parse("{\"a\": 1, \"b\": {\"c\": 2, \"d\": 3}, \"e\": [{\"f\": 4}, {\"g\": 5}]}");
        assertEquals(7, ContentChunking.countJsonKeys(data, 2));
        JsonNode deep = parse("{\"a\": {\"b\": {\"c\": {\"d\": 1}}}}");
        assertEquals(1, ContentChunking.countJsonKeys(deep, 1));
        assertEquals(2, ContentChunking.countJsonKeys(deep, 2));
    }

    // TestTextDensityEstimation

    @Test
    void textDensity() {
        withSettings(0.01, null, () -> {
            String text = ("Alice met Bob at Acme Corp. Then Carol and David joined them. "
                    + "Eve from Globex introduced Frank and Grace. Later Henry and Iris arrived from Initech. ")
                    .repeat(10);
            assertTrue(ContentChunking.textLikelyDense(text, ContentChunking.estimateTokens(text)));
        });
        withSettings(0.05, null, () -> {
            String prose = ("the sun was setting over the horizon as the old man walked slowly\n"
                    + "down the dusty road. he had been traveling for many days and his\n"
                    + "feet were tired.").repeat(10);
            assertFalse(ContentChunking.textLikelyDense(prose, ContentChunking.estimateTokens(prose)));
            String starters = "This is a sentence. Another one follows. Yet another here. ".repeat(50);
            assertFalse(ContentChunking.textLikelyDense(starters, ContentChunking.estimateTokens(starters)));
        });
    }

    // TestGenerateCoveringChunks

    @Test
    void coveringChunksSmallInputs() {
        List<ContentChunking.CoveringChunk<String>> empty = ContentChunking.generateCoveringChunks(List.of(), 3);
        assertEquals(1, empty.size());
        assertTrue(empty.get(0).getItems().isEmpty());

        List<ContentChunking.CoveringChunk<String>> single = ContentChunking.generateCoveringChunks(List.of("A"), 3);
        assertEquals(List.of("A"), single.get(0).getItems());
        assertEquals(List.of(0), single.get(0).getIndices());

        List<ContentChunking.CoveringChunk<String>> fit =
                ContentChunking.generateCoveringChunks(List.of("A", "B", "C", "D"), 4);
        assertEquals(1, fit.size());
        assertEquals(List.of(0, 1, 2, 3), fit.get(0).getIndices());
    }

    @Test
    void coveringChunksK2CoverEachPairOnce() {
        List<ContentChunking.CoveringChunk<Integer>> result = ContentChunking.generateCoveringChunks(range(4), 2);
        result.forEach(chunk -> assertEquals(2, chunk.getIndices().size()));
        assertEquals(6, result.size());
        assertEquals(allPairs(4), coveredPairs(result));
    }

    @ParameterizedTest
    @CsvSource({"6, 3, 5", "10, 4, 1"})
    void coveringChunksCoverEveryPair(int n, int k, int minChunks) {
        List<ContentChunking.CoveringChunk<Integer>> result = ContentChunking.generateCoveringChunks(range(n), k);
        result.forEach(chunk -> assertEquals(k, chunk.getIndices().size()));
        assertTrue(result.size() >= minChunks);
        assertEquals(allPairs(n), coveredPairs(result));
    }

    @Test
    void coveringChunkIndicesMapToItems() {
        List<String> items = List.of("Alice", "Bob", "Carol", "Dave", "Eve");
        for (ContentChunking.CoveringChunk<String> chunk : ContentChunking.generateCoveringChunks(items, 3)) {
            for (int i = 0; i < chunk.getIndices().size(); i++) {
                assertEquals(items.get(chunk.getIndices().get(i)), chunk.getItems().get(i));
            }
        }
    }

    @Test
    void coveringChunksAreDeterministicWhenEnumerated() {
        List<ContentChunking.CoveringChunk<Integer>> first = ContentChunking.generateCoveringChunks(range(8), 3);
        List<ContentChunking.CoveringChunk<Integer>> second = ContentChunking.generateCoveringChunks(range(8), 3);
        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            assertEquals(first.get(i).getIndices(), second.get(i).getIndices());
        }
    }

    @ParameterizedTest
    @CsvSource({"30, 15", "50, 5", "100, 4", "20, 10", "30, 5"})
    void sampledCoveringChunksCoverEveryPair(int n, int k) {
        List<ContentChunking.CoveringChunk<Integer>> result = ContentChunking.generateCoveringChunks(range(n), k);
        result.forEach(chunk -> assertTrue(chunk.getIndices().size() <= k));
        assertEquals(allPairs(n), coveredPairs(result));
    }
}
