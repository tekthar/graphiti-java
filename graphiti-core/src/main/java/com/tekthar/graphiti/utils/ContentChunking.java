// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/content_chunking.py and the CHUNK_* settings of graphiti_core/helpers.py
// (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.utils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.llm.PythonJson;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.prompts.PythonText;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Splits large, dense episodes into chunks before extraction, as upstream's {@code content_chunking}. Sizes are
 * estimated at {@link #CHARS_PER_TOKEN} characters per token. JSON is split at element or key boundaries, text at
 * paragraphs and then sentences, and conversations at speaker turns or lines; consecutive chunks overlap.
 *
 * <p>The thresholds come from the {@code CHUNK_TOKEN_SIZE}, {@code CHUNK_OVERLAP_TOKENS}, {@code CHUNK_MIN_TOKENS}
 * and {@code CHUNK_DENSITY_THRESHOLD} environment variables, as upstream reads them.
 */
public final class ContentChunking {
    /** Upstream's {@code CHARS_PER_TOKEN}. */
    public static final int CHARS_PER_TOKEN = 4;

    /** Upstream's {@code MAX_COMBINATIONS_TO_EVALUATE}. */
    public static final int MAX_COMBINATIONS_TO_EVALUATE = 1000;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private static final String WS = PythonText.WHITESPACE_CLASS;
    private static final Pattern PARAGRAPH_SPLIT = Pattern.compile("\\n[" + WS + "]*\\n");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[.!?])[" + WS + "]+");
    private static final Pattern SPEAKER_PATTERN = Pattern.compile(
            "^([A-Za-z_][A-Za-z0-9_" + WS + "]*):(.+?)(?=^[A-Za-z_][A-Za-z0-9_" + WS + "]*:|$)",
            Pattern.MULTILINE | Pattern.DOTALL | Pattern.UNIX_LINES);
    private static final Pattern SPEAKER_SPLIT = Pattern.compile("(?=^[A-Za-z_][A-Za-z0-9_" + WS + "]*:)",
            Pattern.MULTILINE | Pattern.UNIX_LINES);

    private static final String WORD_PUNCTUATION = ".,!?;:'\"()[]{}";

    private static volatile int chunkTokenSize = readInt("CHUNK_TOKEN_SIZE", 3000);
    private static volatile int chunkOverlapTokens = readInt("CHUNK_OVERLAP_TOKENS", 200);
    private static volatile int chunkMinTokens = readInt("CHUNK_MIN_TOKENS", 1000);
    private static volatile double chunkDensityThreshold = readDouble("CHUNK_DENSITY_THRESHOLD", 0.15);

    private ContentChunking() {
    }

    /** Upstream's {@code CHUNK_TOKEN_SIZE}: the target chunk size, in tokens. */
    public static int getChunkTokenSize() {
        return chunkTokenSize;
    }

    static void setChunkTokenSize(int value) {
        chunkTokenSize = value;
    }

    /** Upstream's {@code CHUNK_OVERLAP_TOKENS}: the overlap between consecutive chunks, in tokens. */
    public static int getChunkOverlapTokens() {
        return chunkOverlapTokens;
    }

    static void setChunkOverlapTokens(int value) {
        chunkOverlapTokens = value;
    }

    /** Upstream's {@code CHUNK_MIN_TOKENS}: content smaller than this is never chunked. */
    public static int getChunkMinTokens() {
        return chunkMinTokens;
    }

    static void setChunkMinTokens(int value) {
        chunkMinTokens = value;
    }

    /** Upstream's {@code CHUNK_DENSITY_THRESHOLD}: the entity density above which content is chunked. */
    public static double getChunkDensityThreshold() {
        return chunkDensityThreshold;
    }

    static void setChunkDensityThreshold(double value) {
        chunkDensityThreshold = value;
    }

    /** An estimate of the number of tokens in {@code text}. */
    public static int estimateTokens(String text) {
        Objects.requireNonNull(text, "text");
        return text.length() / CHARS_PER_TOKEN;
    }

    /** Whether content is large and dense enough to chunk before extraction. */
    public static boolean shouldChunk(String content, EpisodeType episodeType) {
        int tokens = estimateTokens(content);
        if (tokens < chunkMinTokens) {
            return false;
        }
        return episodeType == EpisodeType.JSON ? jsonLikelyDense(content, tokens) : textLikelyDense(content, tokens);
    }

    /** Whether JSON content likely holds many entities: many array elements or keys per token. */
    public static boolean jsonLikelyDense(String content, int tokens) {
        JsonNode data = tryParse(content);
        if (data == null) {
            return textLikelyDense(content, tokens);
        }
        if (data.isArray()) {
            double density = tokens > 0 ? (double) data.size() / tokens * 1000 : 0;
            return density > chunkDensityThreshold * 1000;
        }
        if (data.isObject()) {
            int keyCount = countJsonKeys(data, 2, 0);
            double density = tokens > 0 ? (double) keyCount / tokens * 1000 : 0;
            return density > chunkDensityThreshold * 1000;
        }
        return false;
    }

    /** {@link #countJsonKeys(JsonNode, int, int)} from the top. */
    public static int countJsonKeys(JsonNode data, int maxDepth) {
        return countJsonKeys(data, maxDepth, 0);
    }

    /** Counts the keys of a JSON object and of the objects nested in it, down to {@code maxDepth} levels. */
    public static int countJsonKeys(JsonNode data, int maxDepth, int currentDepth) {
        Objects.requireNonNull(data, "data");
        if (currentDepth >= maxDepth || !data.isObject()) {
            return 0;
        }
        int count = data.size();
        for (JsonNode value : data) {
            if (value.isObject()) {
                count += countJsonKeys(value, maxDepth, currentDepth + 1);
            } else if (value.isArray()) {
                for (JsonNode item : value) {
                    if (item.isObject()) {
                        count += countJsonKeys(item, maxDepth, currentDepth + 1);
                    }
                }
            }
        }
        return count;
    }

    /** Whether text likely names many entities: many capitalized words that do not start a sentence. */
    public static boolean textLikelyDense(String content, int tokens) {
        Objects.requireNonNull(content, "content");
        if (tokens == 0) {
            return false;
        }
        List<String> words = PythonText.split(content);
        if (words.isEmpty()) {
            return false;
        }
        int capitalizedCount = 0;
        for (int i = 1; i < words.size(); i++) {
            String previous = PythonText.rstrip(words.get(i - 1));
            if (previous.isEmpty() || ".!?".indexOf(previous.charAt(previous.length() - 1)) >= 0) {
                continue;
            }
            String cleaned = trim(words.get(i), WORD_PUNCTUATION);
            if (!cleaned.isEmpty() && Unicode15.isUpperCase(cleaned.codePointAt(0)) && !pyIsUpper(cleaned)) {
                capitalizedCount++;
            }
        }
        double density = (double) capitalizedCount / tokens * 1000;
        return density > chunkDensityThreshold * 500;
    }

    /** {@link #chunkJsonContent(String, Integer, Integer)} with the default sizes. */
    public static List<String> chunkJsonContent(String content) {
        return chunkJsonContent(content, null, null);
    }

    /**
     * Splits JSON at element or key boundaries. Invalid JSON is split as text; a scalar is returned as it is.
     *
     * @param chunkSizeTokens the chunk size; {@code null} or 0 uses {@link #getChunkTokenSize()}
     * @param overlapTokens the overlap; {@code null} or 0 uses {@link #getChunkOverlapTokens()}
     */
    public static List<String> chunkJsonContent(String content, Integer chunkSizeTokens, Integer overlapTokens) {
        int chunkSize = or(chunkSizeTokens, chunkTokenSize);
        int overlap = or(overlapTokens, chunkOverlapTokens);
        int chunkSizeChars = chunkSize * CHARS_PER_TOKEN;
        int overlapChars = overlap * CHARS_PER_TOKEN;

        JsonNode data = tryParse(content);
        if (data == null) {
            return chunkTextContent(content, chunkSize, overlap);
        }
        if (data.isArray()) {
            return chunkJsonArray(elements(data), chunkSizeChars, overlapChars);
        }
        if (data.isObject()) {
            return chunkJsonObject(data, chunkSizeChars, overlapChars);
        }
        return list(content);
    }

    /** {@link #chunkTextContent(String, Integer, Integer)} with the default sizes. */
    public static List<String> chunkTextContent(String content) {
        return chunkTextContent(content, null, null);
    }

    /**
     * Splits text at paragraphs, then sentences, then spaces.
     *
     * @param chunkSizeTokens the chunk size; {@code null} or 0 uses {@link #getChunkTokenSize()}
     * @param overlapTokens the overlap; {@code null} or 0 uses {@link #getChunkOverlapTokens()}
     */
    public static List<String> chunkTextContent(String content, Integer chunkSizeTokens, Integer overlapTokens) {
        Objects.requireNonNull(content, "content");
        int chunkSizeChars = or(chunkSizeTokens, chunkTokenSize) * CHARS_PER_TOKEN;
        int overlapChars = or(overlapTokens, chunkOverlapTokens) * CHARS_PER_TOKEN;

        if (content.length() <= chunkSizeChars) {
            return list(content);
        }

        String[] paragraphs = PARAGRAPH_SPLIT.split(content, -1);
        List<String> chunks = new ArrayList<>();
        List<String> currentChunk = new ArrayList<>();
        int currentSize = 0;

        for (String rawParagraph : paragraphs) {
            String paragraph = PythonText.strip(rawParagraph);
            if (paragraph.isEmpty()) {
                continue;
            }
            int paraSize = paragraph.length();
            if (paraSize > chunkSizeChars) {
                if (!currentChunk.isEmpty()) {
                    chunks.add(String.join("\n\n", currentChunk));
                    currentChunk = new ArrayList<>();
                    currentSize = 0;
                }
                chunks.addAll(chunkBySentences(paragraph, chunkSizeChars, overlapChars));
                continue;
            }
            if (!currentChunk.isEmpty() && currentSize + paraSize + 2 > chunkSizeChars) {
                chunks.add(String.join("\n\n", currentChunk));
                String overlapText = getOverlapText(String.join("\n\n", currentChunk), overlapChars);
                currentChunk = new ArrayList<>();
                if (!overlapText.isEmpty()) {
                    currentChunk.add(overlapText);
                    currentSize = overlapText.length();
                } else {
                    currentSize = 0;
                }
            }
            currentChunk.add(paragraph);
            currentSize += paraSize + 2;
        }

        if (!currentChunk.isEmpty()) {
            chunks.add(String.join("\n\n", currentChunk));
        }
        return chunks.isEmpty() ? list(content) : chunks;
    }

    /** {@link #chunkMessageContent(String, Integer, Integer)} with the default sizes. */
    public static List<String> chunkMessageContent(String content) {
        return chunkMessageContent(content, null, null);
    }

    /**
     * Splits a conversation: a JSON array of messages at message boundaries, {@code Speaker: text} turns at turn
     * boundaries, anything else at lines.
     *
     * @param chunkSizeTokens the chunk size; {@code null} or 0 uses {@link #getChunkTokenSize()}
     * @param overlapTokens the overlap; {@code null} or 0 uses {@link #getChunkOverlapTokens()}
     */
    public static List<String> chunkMessageContent(String content, Integer chunkSizeTokens, Integer overlapTokens) {
        Objects.requireNonNull(content, "content");
        int chunkSizeChars = or(chunkSizeTokens, chunkTokenSize) * CHARS_PER_TOKEN;
        int overlapChars = or(overlapTokens, chunkOverlapTokens) * CHARS_PER_TOKEN;

        if (content.length() <= chunkSizeChars) {
            return list(content);
        }
        JsonNode data = tryParse(content);
        if (data != null && data.isArray()) {
            return chunkJsonArray(elements(data), chunkSizeChars, overlapChars);
        }
        if (SPEAKER_PATTERN.matcher(content).find()) {
            return chunkSpeakerMessages(content, chunkSizeChars, overlapChars);
        }
        return chunkByLines(content, chunkSizeChars, overlapChars);
    }

    /** A chunk of {@link #generateCoveringChunks}: some items and their indices in the input. */
    public static final class CoveringChunk<T> {
        private final List<T> items;
        private final List<Integer> indices;

        CoveringChunk(List<T> items, List<Integer> indices) {
            this.items = Collections.unmodifiableList(items);
            this.indices = Collections.unmodifiableList(indices);
        }

        /** The items in the chunk. */
        public List<T> getItems() {
            return items;
        }

        /** The items' indices in the input, in the same order. */
        public List<Integer> getIndices() {
            return indices;
        }
    }

    /**
     * Groups items into chunks of at most {@code k} so that every pair of items shares at least one chunk, greedily
     * (upstream {@code generate_covering_chunks}). With few combinations every one is evaluated, so the result is
     * deterministic; otherwise up to {@link #MAX_COMBINATIONS_TO_EVALUATE} random ones are sampled per step, and pairs
     * left over get a chunk of two.
     */
    public static <T> List<CoveringChunk<T>> generateCoveringChunks(List<T> items, int k) {
        Objects.requireNonNull(items, "items");
        int n = items.size();
        List<CoveringChunk<T>> chunks = new ArrayList<>();
        if (n <= k) {
            List<Integer> all = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                all.add(i);
            }
            chunks.add(new CoveringChunk<>(new ArrayList<>(items), all));
            return chunks;
        }

        Set<Long> uncoveredPairs = new LinkedHashSet<>();
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                uncoveredPairs.add(pair(i, j));
            }
        }
        boolean useSampling = combinations(n, k) > MAX_COMBINATIONS_TO_EVALUATE;

        while (!uncoveredPairs.isEmpty()) {
            int[] bestChunkIndices = null;
            int bestCoveredCount = 0;
            Iterator<int[]> candidates = useSampling ? sampleCombinations(n, k) : enumerateCombinations(n, k);
            while (candidates.hasNext()) {
                int[] chunkIndices = candidates.next();
                int coveredCount = coveredCount(chunkIndices, uncoveredPairs);
                if (coveredCount > bestCoveredCount) {
                    bestCoveredCount = coveredCount;
                    bestChunkIndices = chunkIndices.clone();
                }
            }
            if (bestChunkIndices == null || bestCoveredCount == 0) {
                break;
            }
            for (int a = 0; a < bestChunkIndices.length; a++) {
                for (int b = a + 1; b < bestChunkIndices.length; b++) {
                    uncoveredPairs.remove(pair(bestChunkIndices[a], bestChunkIndices[b]));
                }
            }
            List<T> chunkItems = new ArrayList<>(bestChunkIndices.length);
            List<Integer> chunkIndices = new ArrayList<>(bestChunkIndices.length);
            for (int index : bestChunkIndices) {
                chunkItems.add(items.get(index));
                chunkIndices.add(index);
            }
            chunks.add(new CoveringChunk<>(chunkItems, chunkIndices));
        }

        for (long remaining : uncoveredPairs) {
            int first = (int) (remaining >>> 32);
            int second = (int) remaining;
            chunks.add(new CoveringChunk<>(Arrays.asList(items.get(first), items.get(second)),
                    Arrays.asList(first, second)));
        }
        return chunks;
    }

    private static int coveredCount(int[] indices, Set<Long> uncoveredPairs) {
        int count = 0;
        for (int a = 0; a < indices.length; a++) {
            for (int b = a + 1; b < indices.length; b++) {
                if (uncoveredPairs.contains(pair(indices[a], indices[b]))) {
                    count++;
                }
            }
        }
        return count;
    }

    private static List<String> chunkJsonArray(List<JsonNode> data, int chunkSizeChars, int overlapChars) {
        if (data.isEmpty()) {
            return list("[]");
        }
        List<String> chunks = new ArrayList<>();
        List<JsonNode> currentElements = new ArrayList<>();
        int currentSize = 2;
        for (JsonNode element : data) {
            int elementSize = PythonJson.dumps(element).length() + 2;
            if (!currentElements.isEmpty() && currentSize + elementSize > chunkSizeChars) {
                chunks.add(dumpList(currentElements));
                currentElements = getOverlapElements(currentElements, overlapChars);
                currentSize = !currentElements.isEmpty() ? dumpList(currentElements).length() : 2;
            }
            currentElements.add(element);
            currentSize += elementSize;
        }
        if (!currentElements.isEmpty()) {
            chunks.add(dumpList(currentElements));
        }
        return chunks.isEmpty() ? list("[]") : chunks;
    }

    private static List<JsonNode> getOverlapElements(List<JsonNode> elements, int overlapChars) {
        List<JsonNode> overlap = new ArrayList<>();
        int currentSize = 2;
        for (int i = elements.size() - 1; i >= 0; i--) {
            int elementSize = PythonJson.dumps(elements.get(i)).length() + 2;
            if (currentSize + elementSize > overlapChars) {
                break;
            }
            overlap.add(0, elements.get(i));
            currentSize += elementSize;
        }
        return overlap;
    }

    private static List<String> chunkJsonObject(JsonNode data, int chunkSizeChars, int overlapChars) {
        if (data.size() == 0) {
            return list("{}");
        }
        List<String> chunks = new ArrayList<>();
        List<Map.Entry<String, JsonNode>> currentDict = new ArrayList<>();
        int currentSize = 2;
        Iterator<Map.Entry<String, JsonNode>> fields = data.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            Map.Entry<String, JsonNode> entry = new AbstractMap.SimpleImmutableEntry<>(field.getKey(), field.getValue());
            int entrySize = dumpEntries(Collections.singletonList(entry)).length();
            if (!currentDict.isEmpty() && currentSize + entrySize > chunkSizeChars) {
                chunks.add(dumpEntries(currentDict));
                currentDict = getOverlapEntries(currentDict, overlapChars);
                currentSize = !currentDict.isEmpty() ? dumpEntries(currentDict).length() : 2;
            }
            // dict[key] = value: a repeated key (from the overlap) keeps its position.
            int existing = -1;
            for (int i = 0; i < currentDict.size(); i++) {
                if (currentDict.get(i).getKey().equals(entry.getKey())) {
                    existing = i;
                    break;
                }
            }
            if (existing >= 0) {
                currentDict.set(existing, entry);
            } else {
                currentDict.add(entry);
            }
            currentSize += entrySize;
        }
        if (!currentDict.isEmpty()) {
            chunks.add(dumpEntries(currentDict));
        }
        return chunks.isEmpty() ? list("{}") : chunks;
    }

    private static List<Map.Entry<String, JsonNode>> getOverlapEntries(List<Map.Entry<String, JsonNode>> entries,
            int overlapChars) {
        List<Map.Entry<String, JsonNode>> overlap = new ArrayList<>();
        int currentSize = 2;
        for (int i = entries.size() - 1; i >= 0; i--) {
            int entrySize = dumpEntries(Collections.singletonList(entries.get(i))).length();
            if (currentSize + entrySize > overlapChars) {
                break;
            }
            overlap.add(0, entries.get(i));
            currentSize += entrySize;
        }
        return overlap;
    }

    private static List<String> chunkBySentences(String text, int chunkSizeChars, int overlapChars) {
        String[] sentences = SENTENCE_SPLIT.split(text, -1);
        List<String> chunks = new ArrayList<>();
        List<String> currentChunk = new ArrayList<>();
        int currentSize = 0;
        for (String rawSentence : sentences) {
            String sentence = PythonText.strip(rawSentence);
            if (sentence.isEmpty()) {
                continue;
            }
            int sentSize = sentence.length();
            if (sentSize > chunkSizeChars) {
                if (!currentChunk.isEmpty()) {
                    chunks.add(String.join(" ", currentChunk));
                    currentChunk = new ArrayList<>();
                    currentSize = 0;
                }
                chunks.addAll(chunkBySize(sentence, chunkSizeChars, overlapChars));
                continue;
            }
            if (!currentChunk.isEmpty() && currentSize + sentSize + 1 > chunkSizeChars) {
                chunks.add(String.join(" ", currentChunk));
                String overlapText = getOverlapText(String.join(" ", currentChunk), overlapChars);
                currentChunk = new ArrayList<>();
                if (!overlapText.isEmpty()) {
                    currentChunk.add(overlapText);
                    currentSize = overlapText.length();
                } else {
                    currentSize = 0;
                }
            }
            currentChunk.add(sentence);
            currentSize += sentSize + 1;
        }
        if (!currentChunk.isEmpty()) {
            chunks.add(String.join(" ", currentChunk));
        }
        return chunks;
    }

    private static List<String> chunkBySize(String text, int chunkSizeChars, int overlapChars) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + chunkSizeChars, text.length());
            if (end < text.length() && end > start) {
                int spaceIndex = text.lastIndexOf(' ', end - 1);
                if (spaceIndex > start) {
                    end = spaceIndex;
                }
            }
            chunks.add(PythonText.strip(text.substring(start, end)));
            int minProgress = Math.max(1, chunkSizeChars - overlapChars);
            start = Math.max(start + minProgress, end - overlapChars);
        }
        return chunks;
    }

    private static String getOverlapText(String text, int overlapChars) {
        if (text.length() <= overlapChars) {
            return text;
        }
        int overlapStart = text.length() - overlapChars;
        int spaceIndex = text.indexOf(' ', overlapStart);
        return spaceIndex != -1 ? text.substring(spaceIndex + 1) : text.substring(overlapStart);
    }

    private static List<String> chunkSpeakerMessages(String content, int chunkSizeChars, int overlapChars) {
        List<String> messages = Arrays.stream(SPEAKER_SPLIT.split(content, -1))
                .map(PythonText::strip)
                .filter(message -> !message.isEmpty())
                .collect(Collectors.toList());
        if (messages.isEmpty()) {
            return list(content);
        }
        List<String> chunks = new ArrayList<>();
        List<String> currentMessages = new ArrayList<>();
        int currentSize = 0;
        for (String message : messages) {
            int messageSize = message.length();
            if (messageSize > chunkSizeChars) {
                if (!currentMessages.isEmpty()) {
                    chunks.add(String.join("\n", currentMessages));
                    currentMessages = new ArrayList<>();
                    currentSize = 0;
                }
                chunks.add(message);
                continue;
            }
            if (!currentMessages.isEmpty() && currentSize + messageSize + 1 > chunkSizeChars) {
                chunks.add(String.join("\n", currentMessages));
                currentMessages = getOverlapMessages(currentMessages, overlapChars);
                currentSize = currentMessages.stream().mapToInt(String::length).sum() + currentMessages.size() - 1;
            }
            currentMessages.add(message);
            currentSize += messageSize + 1;
        }
        if (!currentMessages.isEmpty()) {
            chunks.add(String.join("\n", currentMessages));
        }
        return chunks.isEmpty() ? list(content) : chunks;
    }

    private static List<String> getOverlapMessages(List<String> messages, int overlapChars) {
        List<String> overlap = new ArrayList<>();
        int currentSize = 0;
        for (int i = messages.size() - 1; i >= 0; i--) {
            int messageSize = messages.get(i).length() + 1;
            if (currentSize + messageSize > overlapChars) {
                break;
            }
            overlap.add(0, messages.get(i));
            currentSize += messageSize;
        }
        return overlap;
    }

    private static List<String> chunkByLines(String content, int chunkSizeChars, int overlapChars) {
        String[] lines = content.split("\n", -1);
        List<String> chunks = new ArrayList<>();
        List<String> currentLines = new ArrayList<>();
        int currentSize = 0;
        for (String line : lines) {
            int lineSize = line.length() + 1;
            if (!currentLines.isEmpty() && currentSize + lineSize > chunkSizeChars) {
                chunks.add(String.join("\n", currentLines));
                String overlap = getOverlapText(String.join("\n", currentLines), overlapChars);
                if (!overlap.isEmpty()) {
                    currentLines = new ArrayList<>(Arrays.asList(overlap.split("\n", -1)));
                    currentSize = overlap.length();
                } else {
                    currentLines = new ArrayList<>();
                    currentSize = 0;
                }
            }
            currentLines.add(line);
            currentSize += lineSize;
        }
        if (!currentLines.isEmpty()) {
            chunks.add(String.join("\n", currentLines));
        }
        return chunks.isEmpty() ? list(content) : chunks;
    }

    private static long pair(int a, int b) {
        int lo = Math.min(a, b);
        int hi = Math.max(a, b);
        return ((long) lo << 32) | (hi & 0xffffffffL);
    }

    private static double combinations(int n, int k) {
        double result = 1;
        for (int i = 1; i <= k; i++) {
            result = result * (n - k + i) / i;
        }
        return Math.rint(result);
    }

    // itertools.combinations(range(n), k), in lexicographic order. The same array is returned each time.
    private static Iterator<int[]> enumerateCombinations(int n, int k) {
        return new Iterator<int[]>() {
            private final int[] indices = initial(k);
            private boolean started;
            private boolean done = k > n;

            @Override
            public boolean hasNext() {
                if (done) {
                    return false;
                }
                if (!started) {
                    return true;
                }
                int i = k - 1;
                while (i >= 0 && indices[i] == i + n - k) {
                    i--;
                }
                return i >= 0;
            }

            @Override
            public int[] next() {
                if (!started) {
                    started = true;
                    return indices;
                }
                int i = k - 1;
                while (i >= 0 && indices[i] == i + n - k) {
                    i--;
                }
                if (i < 0) {
                    done = true;
                    throw new java.util.NoSuchElementException();
                }
                indices[i]++;
                for (int j = i + 1; j < k; j++) {
                    indices[j] = indices[j - 1] + 1;
                }
                return indices;
            }
        };
    }

    private static int[] initial(int k) {
        int[] indices = new int[k];
        for (int i = 0; i < k; i++) {
            indices[i] = i;
        }
        return indices;
    }

    // Up to MAX_COMBINATIONS_TO_EVALUATE distinct random combinations, giving up after three times as many draws.
    private static Iterator<int[]> sampleCombinations(int n, int k) {
        List<int[]> samples = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int[] pool = initial(n);
        int totalAttempts = 0;
        ThreadLocalRandom random = ThreadLocalRandom.current();
        while (samples.size() < MAX_COMBINATIONS_TO_EVALUATE) {
            totalAttempts++;
            if (totalAttempts > MAX_COMBINATIONS_TO_EVALUATE * 3) {
                break;
            }
            // random.sample(range(n), k), sorted: a partial Fisher-Yates shuffle of the pool.
            for (int i = 0; i < k; i++) {
                int j = random.nextInt(i, n);
                int tmp = pool[i];
                pool[i] = pool[j];
                pool[j] = tmp;
            }
            int[] combination = Arrays.copyOf(pool, k);
            Arrays.sort(combination);
            if (seen.add(Arrays.toString(combination))) {
                samples.add(combination);
            }
        }
        return samples.iterator();
    }

    private static String dumpList(List<JsonNode> elements) {
        return elements.stream().map(PythonJson::dumps).collect(Collectors.joining(", ", "[", "]"));
    }

    private static String dumpEntries(List<Map.Entry<String, JsonNode>> entries) {
        return entries.stream().map(entry -> {
            StringBuilder sb = new StringBuilder();
            PythonJson.writeString(sb, entry.getKey());
            return sb.append(": ").append(PythonJson.dumps(entry.getValue())).toString();
        }).collect(Collectors.joining(", ", "{", "}"));
    }

    private static List<JsonNode> elements(JsonNode array) {
        List<JsonNode> list = new ArrayList<>(array.size());
        array.forEach(list::add);
        return list;
    }

    private static JsonNode tryParse(String content) {
        try {
            JsonNode node = MAPPER.readTree(content);
            return node == null || node.isMissingNode() ? null : node;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    // Python's str.isupper(): at least one cased character, and no lowercase one.
    private static boolean pyIsUpper(String text) {
        boolean hasCased = false;
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            if (Unicode15.isLowerCase(c)) {
                return false;
            }
            if (Unicode15.isUpperCase(c)) {
                hasCased = true;
            }
            i += Character.charCount(c);
        }
        return hasCased;
    }

    private static String trim(String text, String characters) {
        int start = 0;
        int end = text.length();
        while (start < end && characters.indexOf(text.charAt(start)) >= 0) {
            start++;
        }
        while (end > start && characters.indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return text.substring(start, end);
    }

    private static List<String> list(String value) {
        List<String> result = new ArrayList<>(1);
        result.add(value);
        return result;
    }

    private static int or(Integer value, int fallback) {
        return value != null && value != 0 ? value : fallback;
    }

    private static int readInt(String name, int fallback) {
        String value = System.getenv(name);
        if (value != null) {
            try {
                return Integer.parseInt(value.strip());
            } catch (NumberFormatException e) {
                // Fall through to the default.
            }
        }
        return fallback;
    }

    private static double readDouble(String name, double fallback) {
        String value = System.getenv(name);
        if (value != null) {
            try {
                return Double.parseDouble(value.strip());
            } catch (NumberFormatException e) {
                // Fall through to the default.
            }
        }
        return fallback;
    }
}
