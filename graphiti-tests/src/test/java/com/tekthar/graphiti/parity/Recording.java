// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Parity.Tests/Recording.cs (no upstream counterpart).

package com.tekthar.graphiti.parity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.prompts.Message;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A recording made by {@code parity/python/run_upstream.py --record}: every prompt upstream sent with its answer, and
 * every embedding.
 */
final class Recording {
    static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<String, RecordedCall> calls;
    private final Map<String, float[]> embeddings;
    private final JsonNode settings;

    private Recording(Map<String, RecordedCall> calls, Map<String, float[]> embeddings, JsonNode settings) {
        this.calls = calls;
        this.embeddings = embeddings;
        this.settings = settings;
    }

    /** Recorded LLM calls by {@link #key}. */
    Map<String, RecordedCall> calls() {
        return calls;
    }

    /** Recorded embeddings by input text. */
    Map<String, float[]> embeddings() {
        return embeddings;
    }

    /** The models and settings the recording was made with. */
    JsonNode settings() {
        return settings;
    }

    /** The embedding size the recording was made with. */
    int embeddingDim() {
        return settings.get("embedding_dim").asInt();
    }

    /**
     * The replay key: SHA-256 of the prompt messages as the prompt library built them, as {@code recording_key()} in
     * {@code run_upstream.py}: {@code role U+241F content}, joined with {@code U+241E}.
     */
    static String keyOfPairs(List<String[]> messages) {
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < messages.size(); i++) {
            if (i > 0) {
                joined.append('␞');
            }
            joined.append(messages.get(i)[0]).append('␟').append(messages.get(i)[1]);
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(joined.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The replay key of library-built messages. */
    static String key(List<Message> messages) {
        List<String[]> pairs = new ArrayList<>();
        for (Message m : messages) {
            pairs.add(new String[] {m.getRole(), m.getContent()});
        }
        return keyOfPairs(pairs);
    }

    /** Loads {@code parity/recordings/<dataset>.recording.json}. */
    static Recording load(String dataset) {
        JsonNode root = ParityPaths.read(ParityPaths.recording(dataset));
        Map<String, RecordedCall> calls = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> llm = root.get("llm").fields();
        while (llm.hasNext()) {
            Map.Entry<String, JsonNode> call = llm.next();
            JsonNode v = call.getValue();
            List<String[]> messages = new ArrayList<>();
            for (JsonNode m : v.get("messages")) {
                messages.add(new String[] {m.get("role").asText(), m.get("content").asText()});
            }
            calls.put(call.getKey(), new RecordedCall(textOrNull(v.get("prompt_name")),
                    textOrNull(v.get("response_model")), Collections.unmodifiableList(messages), v.get("response")));
        }

        Map<String, float[]> embeddings = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> e = root.get("embeddings").fields();
        while (e.hasNext()) {
            Map.Entry<String, JsonNode> entry = e.next();
            byte[] bytes = Base64.getDecoder().decode(entry.getValue().asText());
            ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            float[] vector = new float[bytes.length / Float.BYTES];
            for (int i = 0; i < vector.length; i++) {
                vector[i] = buffer.getFloat();
            }
            embeddings.put(entry.getKey(), vector);
        }
        return new Recording(Collections.unmodifiableMap(calls), Collections.unmodifiableMap(embeddings),
                root.get("settings"));
    }

    private static String textOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    /** One recorded LLM call from Python Graphiti. Messages are {@code [role, content]} pairs. */
    static final class RecordedCall {
        final String promptName;
        final String responseModel;
        final List<String[]> messages;
        final JsonNode response;

        RecordedCall(String promptName, String responseModel, List<String[]> messages, JsonNode response) {
            this.promptName = promptName;
            this.responseModel = responseModel;
            this.messages = messages;
            this.response = response;
        }

        String system() {
            return messages.get(0)[1];
        }

        String user() {
            return messages.get(messages.size() - 1)[1];
        }
    }

    /** Where the parity files are: {@code parity/} at the repository root. */
    static final class ParityPaths {
        private ParityPaths() {
        }

        static Path root() {
            String dir = System.getProperty("graphiti.parity.dir");
            return dir != null ? Paths.get(dir) : Paths.get("..", "parity");
        }

        static Path dataset(String name) {
            return root().resolve("datasets").resolve(name + ".json");
        }

        static Path recording(String name) {
            return root().resolve("recordings").resolve(name + ".recording.json");
        }

        static Path upstream(String name) {
            return root().resolve("recordings").resolve(name + ".upstream.json");
        }

        static JsonNode read(Path path) {
            try {
                return MAPPER.readTree(path.toFile());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
