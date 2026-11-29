// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Parity.Tests/Replay.cs (no upstream counterpart).

package com.tekthar.graphiti.parity;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.GenerateOptions;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.LLMClientResponse;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.prompts.Message;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/** The replay clients: an LLM and an embedder that answer only from a {@link Recording}. */
final class Replay {
    private Replay() {
    }

    /** Thrown when the port sends a prompt or embeds a text upstream never did. */
    static final class UnrecordedCallException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        UnrecordedCallException(String message) {
            super(message);
        }
    }

    /**
     * An LLM client that answers only from a {@link Recording}. A prompt worded differently from upstream has no
     * recording, so the call fails and names the closest recorded prompt and where the two first differ.
     *
     * <p>It overrides the whole {@code generateResponse}, so the key is computed on the messages exactly as the prompt
     * library built them, before the client appends its language instruction or schema (as upstream's recorder).
     */
    static final class ReplayLLMClient extends LLMClient {
        private final Recording recording;

        /** Prompts that were answered, by key. */
        final Map<String, Integer> hits = new ConcurrentHashMap<>();

        /** Every call in order: prompt name and whether it was recorded. */
        final Queue<String> log = new ConcurrentLinkedQueue<>();

        /** Prompts answered from a recording whose candidate list was in a different order. */
        final Queue<String> reordered = new ConcurrentLinkedQueue<>();

        /** Prompts that had no recording. */
        final Queue<String> misses = new ConcurrentLinkedQueue<>();

        ReplayLLMClient(Recording recording) {
            super(LLMConfig.builder().model("replay").build());
            this.recording = recording;
        }

        @Override
        public JsonNode generateResponse(List<Message> messages, Class<?> responseModel, GenerateOptions options,
                CancellationToken cancellationToken) {
            String promptName = options == null ? null : options.getPromptName();
            String key = Recording.key(messages);
            Recording.RecordedCall call = recording.calls().get(key);
            if (call != null) {
                hits.merge(key, 1, Integer::sum);
                log.add("hit  " + promptName);
                getTokenTracker().record(promptName, 0, 0);
                return call.response.deepCopy();
            }

            JsonNode reorderedAnswer = ReorderedLists.tryReplay(promptName, messages.get(0).getContent(),
                    messages.get(messages.size() - 1).getContent(), recording.calls().values());
            if (reorderedAnswer != null) {
                log.add("reordered " + promptName);
                reordered.add(promptName);
                return reorderedAnswer;
            }

            String report = describeMiss(promptName, messages);
            log.add("MISS " + promptName);
            misses.add(report);
            throw new UnrecordedCallException(report);
        }

        @Override
        protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel,
                int maxTokens, ModelSize modelSize, String model, CancellationToken cancellationToken) {
            throw new UnsupportedOperationException("Replay answers in generateResponse.");
        }

        private String describeMiss(String promptName, List<Message> messages) {
            StringBuilder sb = new StringBuilder("No recorded answer for prompt '" + promptName + "'.");
            List<Recording.RecordedCall> candidates = new ArrayList<>();
            for (Recording.RecordedCall c : recording.calls().values()) {
                if (promptName == null ? c.promptName == null : promptName.equals(c.promptName)) {
                    candidates.add(c);
                }
            }
            String user = messages.get(messages.size() - 1).getContent();
            if (candidates.isEmpty()) {
                sb.append(" Upstream never called this prompt in this dataset. The port's user message:\n");
                sb.append(user.length() > 3000 ? user.substring(0, 3000) : user);
                return sb.toString();
            }

            // The closest recorded prompt: the one sharing the longest prefix with ours.
            List<String[]> ourPairs = new ArrayList<>();
            for (Message m : messages) {
                ourPairs.add(new String[] {m.getRole(), m.getContent()});
            }
            String ours = joined(ourPairs);
            String best = null;
            int at = -1;
            for (Recording.RecordedCall c : candidates) {
                String text = joined(c.messages);
                int common = commonPrefix(ours, text);
                if (common > at) {
                    at = common;
                    best = text;
                }
            }
            sb.append(' ').append(candidates.size())
                    .append(" recorded with this name; the closest first differs at character ").append(at)
                    .append(":\n");
            sb.append("  port:     ...").append(excerpt(ours, at)).append("...\n");
            sb.append("  upstream: ...").append(excerpt(best, at)).append("...");
            sb.append("\nThe port's user message:\n").append(user.length() > 4000 ? user.substring(0, 4000) : user);
            return sb.toString();
        }

        private static String joined(List<String[]> messages) {
            List<String> parts = new ArrayList<>();
            for (String[] m : messages) {
                parts.add("[" + m[0] + "]\n" + m[1]);
            }
            return String.join("\n---\n", parts);
        }

        private static int commonPrefix(String a, String b) {
            int n = Math.min(a.length(), b.length());
            int i = 0;
            while (i < n && a.charAt(i) == b.charAt(i)) {
                i++;
            }
            return i;
        }

        private static String excerpt(String text, int at) {
            int start = Math.max(0, at - 60);
            int end = Math.min(text.length(), at + 60);
            try {
                return Recording.MAPPER.writeValueAsString(text.substring(start, end));
            } catch (JsonProcessingException e) {
                return text.substring(start, end);
            }
        }
    }

    /** An embedder that answers only from a {@link Recording}. */
    static final class ReplayEmbedder extends EmbedderClient {
        private final Recording recording;

        /** Texts that had no recorded embedding. */
        final Queue<String> misses = new ConcurrentLinkedQueue<>();

        ReplayEmbedder(Recording recording) {
            this.recording = recording;
        }

        @Override
        public float[] create(String inputData, CancellationToken cancellationToken) {
            float[] vector = recording.embeddings().get(inputData);
            if (vector != null) {
                return vector.clone();
            }
            misses.add(inputData);
            String quoted;
            try {
                quoted = Recording.MAPPER.writeValueAsString(inputData);
            } catch (JsonProcessingException e) {
                quoted = inputData;
            }
            throw new UnrecordedCallException("No recorded embedding for " + quoted + ".");
        }
    }
}
