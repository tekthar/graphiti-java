// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/cache.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A simple on-disk cache of LLM responses, stored as JSON. Upstream keeps the entries in a SQLite file
 * ({@code cache.db}); graphiti-net and graphiti-java keep one JSON file per key in the directory, which needs no
 * native dependency. Only JSON is stored, so reading an entry never runs code. Thread-safe.
 */
public final class LLMCache implements AutoCloseable {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Object lock = new Object();
    private final Path directory;
    private final Logger logger;

    /** Opens (and creates, if needed) a cache in {@code directory}. */
    public LLMCache(String directory) {
        this(Paths.get(requireNonEmpty(directory)), null);
    }

    /**
     * Opens (and creates, if needed) a cache in {@code directory}.
     *
     * @param directory the directory that holds the entries
     * @param logger where corrupted entries are reported; {@code null} uses this class's logger
     */
    public LLMCache(Path directory, Logger logger) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.logger = logger != null ? logger : LoggerFactory.getLogger(LLMCache.class);
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The directory that holds the entries. */
    public Path getDirectory() {
        return directory;
    }

    /** The cached value for {@code key}, or {@code null} if there is none or the entry is corrupted. */
    public JsonNode get(String key) {
        Path path = pathFor(key);
        String text;
        synchronized (lock) {
            if (!Files.exists(path)) {
                return null;
            }
            try {
                text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        try {
            JsonNode node = MAPPER.readTree(text);
            if (node == null || node.isMissingNode()) {
                ProviderLog.corruptedCacheEntry(logger, key);
                return null;
            }
            return node;
        } catch (JsonProcessingException e) {
            ProviderLog.corruptedCacheEntry(logger, key);
            return null;
        }
    }

    /** Stores {@code value} under {@code key}, replacing any earlier value. */
    public void set(String key, JsonNode value) {
        Objects.requireNonNull(value, "value");
        Path path = pathFor(key);
        byte[] json = value.toString().getBytes(StandardCharsets.UTF_8);
        synchronized (lock) {
            Path temp = path.resolveSibling(path.getFileName() + ".tmp");
            try {
                Files.write(temp, json);
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** Releases the cache. Kept for parity with upstream's {@code close()}; there is nothing to release. */
    @Override
    public void close() {
    }

    private Path pathFor(String key) {
        requireNonEmpty(key);
        // Keys are hex digests in practice; escape anything else so a key can't leave the directory.
        StringBuilder safe = new StringBuilder(key.length());
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_') {
                safe.append(c);
            } else {
                safe.append('%').append(String.format(Locale.ROOT, "%04x", (int) c));
            }
        }
        return directory.resolve(safe + ".json");
    }

    private static String requireNonEmpty(String value) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be null or empty.");
        }
        return value;
    }
}
