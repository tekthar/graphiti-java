// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/llm_client/test_cache.py (Graphiti v0.31.2), by way of graphiti-net. The cache stores JSON
// nodes, so upstream's "non-serializable value" case can't happen and is not ported.

package com.tekthar.graphiti.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@SuppressWarnings("try") // Scopes are held, not referenced.
class LLMCacheTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path root;

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertJsonEqual(String expected, JsonNode actual) {
        assertNotNull(actual);
        assertEquals(json(expected), actual);
    }

    @Test
    void getMissingKeyReturnsNull() {
        try (LLMCache cache = new LLMCache(root.resolve("test_cache"), null)) {
            assertNull(cache.get("nonexistent"));
        }
    }

    @Test
    void setAndGet() {
        try (LLMCache cache = new LLMCache(root.resolve("test_cache"), null)) {
            cache.set("key1", json("{\"content\": \"hello\", \"tokens\": 42}"));
            assertJsonEqual("{\"content\": \"hello\", \"tokens\": 42}", cache.get("key1"));
        }
    }

    @Test
    void setOverwritesExisting() {
        try (LLMCache cache = new LLMCache(root.resolve("test_cache"), null)) {
            cache.set("key1", json("{\"version\": 1}"));
            cache.set("key1", json("{\"version\": 2}"));
            assertJsonEqual("{\"version\": 2}", cache.get("key1"));
        }
    }

    @Test
    void multipleKeys() {
        try (LLMCache cache = new LLMCache(root.resolve("test_cache"), null)) {
            cache.set("a", json("{\"val\": 1}"));
            cache.set("b", json("{\"val\": 2}"));
            cache.set("c", json("{\"val\": 3}"));
            assertJsonEqual("{\"val\": 1}", cache.get("a"));
            assertJsonEqual("{\"val\": 2}", cache.get("b"));
            assertJsonEqual("{\"val\": 3}", cache.get("c"));
        }
    }

    @Test
    void complexNestedValue() {
        String value = "{\n  \"choices\": [{\"message\": {\"role\": \"assistant\", \"content\": \"test\"}}],\n"
                + "  \"usage\": {\"prompt_tokens\": 10, \"completion_tokens\": 5},\n"
                + "  \"nested\": {\"a\": [1, 2, 3], \"b\": null, \"c\": true}\n}";
        try (LLMCache cache = new LLMCache(root.resolve("test_cache"), null)) {
            cache.set("complex", json(value));
            assertJsonEqual(value, cache.get("complex"));
        }
    }

    @Test
    void corruptedEntryReturnsNull() throws IOException {
        Path directory = root.resolve("test_cache");
        try (LLMCache cache = new LLMCache(directory, null)) {
            Files.write(directory.resolve("corrupt.json"), "not valid json{{{".getBytes(StandardCharsets.UTF_8));
            assertNull(cache.get("corrupt"));
        }
    }

    @Test
    void createsDirectory() {
        Path directory = root.resolve("nested").resolve("dir").resolve("cache");
        try (LLMCache cache = new LLMCache(directory.toString())) {
            assertTrue(Files.isDirectory(directory));
        }
    }

    @Test
    void persistsAcrossInstances() {
        Path directory = root.resolve("persist_cache");
        try (LLMCache c1 = new LLMCache(directory, null)) {
            c1.set("persist_key", json("{\"data\": \"survives\"}"));
        }
        try (LLMCache c2 = new LLMCache(directory, null)) {
            assertJsonEqual("{\"data\": \"survives\"}", c2.get("persist_key"));
        }
    }

    @Test
    void keysCannotEscapeTheDirectory() throws IOException {
        Path directory = root.resolve("safe");
        try (LLMCache cache = new LLMCache(directory, null)) {
            cache.set("../outside", json("{}"));
            try (Stream<Path> files = Files.list(root)) {
                assertTrue(files.allMatch(Files::isDirectory));
            }
            assertNotNull(cache.get("../outside"));
        }
    }

    @Test
    void closeTwiceDoesNotThrow() {
        LLMCache cache = new LLMCache(root.resolve("close_test"), null);
        cache.close();
        cache.close();
    }
}
