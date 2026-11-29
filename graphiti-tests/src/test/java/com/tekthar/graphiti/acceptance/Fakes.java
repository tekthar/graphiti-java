// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Acceptance.Tests/Fakes.cs (no upstream counterpart).

package com.tekthar.graphiti.acceptance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.crossencoder.CrossEncoderClient;
import com.tekthar.graphiti.crossencoder.RankedPassage;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.LLMClientResponse;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.prompts.Message;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The scripted model, embedder and reranker the acceptance tests run with. */
final class Fakes {
    static final ObjectMapper MAPPER = new ObjectMapper();

    private Fakes() {
    }

    /** One fact the scripted model extracts from an episode. */
    static final class ScriptedFact {
        final String source;
        final String relation;
        final String target;
        final String fact;
        final String validAt;
        final List<String> contradicts;
        final String duplicateOf;

        /**
         * @param source source entity name
         * @param relation relation type, for example {@code WORKS_AT}
         * @param target target entity name
         * @param fact the fact text
         * @param validAt ISO date the fact became true, or {@code null}
         * @param contradicts fact texts this fact contradicts, when they are offered as candidates
         * @param duplicateOf a fact text this fact restates, when it is offered as a duplicate candidate
         */
        ScriptedFact(String source, String relation, String target, String fact, String validAt,
                List<String> contradicts, String duplicateOf) {
            this.source = source;
            this.relation = relation;
            this.target = target;
            this.fact = fact;
            this.validAt = validAt;
            this.contradicts = contradicts;
            this.duplicateOf = duplicateOf;
        }

        ScriptedFact(String source, String relation, String target, String fact) {
            this(source, relation, target, fact, null, null, null);
        }
    }

    /** What the scripted model "reads" in one episode body. */
    static final class ScriptedEpisode {
        final String body;
        final List<String> entities;
        final List<ScriptedFact> facts;

        ScriptedEpisode(String body, List<String> entities, ScriptedFact... facts) {
            this.body = body;
            this.entities = entities;
            this.facts = Arrays.asList(facts);
        }
    }

    /** One call the scripted model received. */
    static final class ScriptedCall {
        final String promptName;
        final GraphitiCallContext context;
        final String text;

        ScriptedCall(String promptName, GraphitiCallContext context, String text) {
            this.promptName = promptName;
            this.context = context;
            this.text = text;
        }
    }

    /**
     * A deterministic LLM that answers each prompt by name from a script keyed by the episode text found in the
     * prompt, so the library's real extraction, deduplication, edge resolution, invalidation and summary code runs:
     * <ul>
     * <li>entity and fact extraction answer with the scripted entities and facts of the episode in the prompt's current
     * message;</li>
     * <li>entity deduplication marks an entity a duplicate only of a candidate with the same name
     * (case-insensitive);</li>
     * <li>fact deduplication reports the scripted duplicate and contradicted facts by their index in the prompt;</li>
     * <li>summaries are the scripted episode bodies present in the prompt that mention the entity.</li>
     * </ul>
     * Any other prompt fails the call.
     */
    static final class ScriptedLlm extends LLMClient {
        static final long INPUT_TOKENS_PER_CALL = 11;
        static final long OUTPUT_TOKENS_PER_CALL = 7;

        // Python's str() of [{'idx': 0, 'fact': '...'}]; scripted facts contain no quotes.
        private static final Pattern INDEXED_FACT = Pattern.compile(
                "'idx': (?<idx>\\d+), 'fact': (?<q>['\"])(?<fact>.*?)\\k<q>\\}");

        private final List<ScriptedEpisode> episodes;
        private final List<ScriptedCall> calls = new ArrayList<>();

        /** Runs before every answer, with the prompt name: block, cancel or count here. */
        volatile BiConsumer<String, CancellationToken> beforeAnswer;

        ScriptedLlm(ScriptedEpisode... episodes) {
            super(LLMConfig.builder().model("scripted").build());
            this.episodes = Arrays.asList(episodes);
        }

        List<ScriptedCall> calls() {
            synchronized (calls) {
                return new ArrayList<>(calls);
            }
        }

        @Override
        protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel,
                int maxTokens, ModelSize modelSize, String model, CancellationToken cancellationToken) {
            GraphitiCallContext context = GraphitiCallContext.current();
            String promptName = context == null || context.getPromptName() == null ? "" : context.getPromptName();
            List<String> parts = new ArrayList<>();
            for (Message m : messages) {
                parts.add(m.getContent());
            }
            String text = String.join("\n", parts);
            synchronized (calls) {
                calls.add(new ScriptedCall(promptName, context, text));
            }

            BiConsumer<String, CancellationToken> hook = beforeAnswer;
            if (hook != null) {
                hook.accept(promptName, cancellationToken);
            }

            JsonNode json;
            switch (promptName) {
                case "extract_nodes.extract_message":
                    json = extractEntities(section(text, "CURRENT MESSAGE"));
                    break;
                case "extract_nodes.extract_text":
                    json = extractEntities(section(text, "TEXT"));
                    break;
                case "extract_edges.edge":
                    json = extractFacts(section(text, "CURRENT_MESSAGE"));
                    break;
                case "dedupe_nodes.nodes":
                    json = dedupeEntities(text);
                    break;
                case "dedupe_edges.resolve_edge":
                    json = resolveFact(text);
                    break;
                case "extract_edges.extract_timestamps":
                    json = parse("{\"valid_at\": null, \"invalid_at\": null}");
                    break;
                case "extract_nodes.extract_summaries_batch":
                    json = summaries(text, "MESSAGES");
                    break;
                case "extract_nodes.extract_entity_summaries_from_episodes":
                    json = summaries(text, "EPISODES");
                    break;
                default:
                    throw new IllegalStateException("The scripted model has no answer for prompt '" + promptName
                            + "'.");
            }
            return new LLMClientResponse(json, INPUT_TOKENS_PER_CALL, OUTPUT_TOKENS_PER_CALL);
        }

        private ScriptedEpisode episodeIn(String section) {
            ScriptedEpisode best = null;
            for (ScriptedEpisode e : episodes) {
                if (section.contains(e.body) && (best == null || e.body.length() > best.body.length())) {
                    best = e;
                }
            }
            if (best == null) {
                throw new IllegalStateException("No scripted episode in: " + section);
            }
            return best;
        }

        private JsonNode extractEntities(String section) {
            ObjectNode root = MAPPER.createObjectNode();
            ArrayNode entities = root.putArray("extracted_entities");
            for (String name : episodeIn(section).entities) {
                entities.addObject().put("name", name).put("entity_type_id", 0);
            }
            return root;
        }

        private JsonNode extractFacts(String section) {
            ObjectNode root = MAPPER.createObjectNode();
            ArrayNode edges = root.putArray("edges");
            for (ScriptedFact f : episodeIn(section).facts) {
                edges.addObject().put("source_entity_name", f.source).put("target_entity_name", f.target)
                        .put("relation_type", f.relation).put("fact", f.fact).put("valid_at", f.validAt)
                        .putNull("invalid_at");
            }
            return root;
        }

        private static JsonNode dedupeEntities(String text) {
            JsonNode extracted = parse(section(text, "ENTITIES"));
            JsonNode existing = parse(section(text, "EXISTING ENTITIES"));
            ObjectNode root = MAPPER.createObjectNode();
            ArrayNode resolutions = root.putArray("entity_resolutions");
            for (JsonNode entity : extracted) {
                String name = entity.get("name").asText();
                int match = -1;
                for (JsonNode c : existing) {
                    if (c.get("name").asText().equalsIgnoreCase(name)) {
                        match = c.get("candidate_id").asInt();
                        break;
                    }
                }
                resolutions.addObject().put("id", entity.get("id").asInt()).put("name", name)
                        .put("duplicate_candidate_id", match);
            }
            return root;
        }

        private JsonNode resolveFact(String text) {
            String newFact = section(text, "NEW FACT").trim();
            ScriptedFact scripted = null;
            for (ScriptedEpisode e : episodes) {
                for (ScriptedFact f : e.facts) {
                    if (scripted == null && f.fact.equals(newFact)) {
                        scripted = f;
                    }
                }
            }
            List<IndexedFact> existing = indexedFacts(section(text, "EXISTING FACTS"));
            List<IndexedFact> candidates = indexedFacts(section(text, "FACT INVALIDATION CANDIDATES"));
            ObjectNode root = MAPPER.createObjectNode();
            ArrayNode duplicates = root.putArray("duplicate_facts");
            for (IndexedFact f : existing) {
                if (scripted != null && f.fact.equals(scripted.duplicateOf)) {
                    duplicates.add(f.idx);
                }
            }
            ArrayNode contradicted = root.putArray("contradicted_facts");
            List<IndexedFact> all = new ArrayList<>(existing);
            all.addAll(candidates);
            for (IndexedFact f : all) {
                if (scripted != null && scripted.contradicts != null && scripted.contradicts.contains(f.fact)) {
                    contradicted.add(f.idx);
                }
            }
            return root;
        }

        private static List<IndexedFact> indexedFacts(String section) {
            List<IndexedFact> result = new ArrayList<>();
            Matcher m = INDEXED_FACT.matcher(section);
            while (m.find()) {
                result.add(new IndexedFact(Integer.parseInt(m.group("idx")), m.group("fact")));
            }
            return result;
        }

        private JsonNode summaries(String text, String episodesTag) {
            String episodesSection = section(text, episodesTag);
            List<ScriptedEpisode> present = new ArrayList<>();
            for (ScriptedEpisode e : episodes) {
                if (episodesSection.contains(e.body)) {
                    present.add(e);
                }
            }
            JsonNode entities = parse(section(text, "ENTITIES"));
            ObjectNode root = MAPPER.createObjectNode();
            ArrayNode summaries = root.putArray("summaries");
            for (JsonNode entity : entities) {
                String name = entity.get("name").asText();
                Set<String> sentences = new LinkedHashSet<>();
                for (ScriptedEpisode e : present) {
                    for (String entityName : e.entities) {
                        if (entityName.equalsIgnoreCase(name)) {
                            sentences.add(e.body);
                            break;
                        }
                    }
                }
                if (!sentences.isEmpty()) {
                    summaries.addObject().put("name", name).put("summary", String.join(" ", sentences));
                }
            }
            return root;
        }

        /** The text between the last {@code <tag>} and the {@code </tag>} after it. */
        private static String section(String text, String tag) {
            String open = "<" + tag + ">";
            int start = text.lastIndexOf(open);
            if (start < 0) {
                throw new IllegalStateException("Prompt has no <" + tag + "> section.");
            }
            start += open.length();
            int end = text.indexOf("</" + tag + ">", start);
            return text.substring(start, end).trim();
        }

        private static JsonNode parse(String json) {
            try {
                return MAPPER.readTree(json);
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        }

        private static final class IndexedFact {
            final int idx;
            final String fact;

            IndexedFact(int idx, String fact) {
                this.idx = idx;
                this.fact = fact;
            }
        }
    }

    /**
     * A deterministic bag-of-words embedder: each word adds to one of {@link #DIMENSION} buckets (stable FNV-1a hash),
     * normalised. Texts sharing words are similar. Records the call context of every call.
     */
    static final class WordHashEmbedder extends EmbedderClient {
        static final int DIMENSION = 64;

        private final List<GraphitiCallContext> contexts = new ArrayList<>();

        List<GraphitiCallContext> contexts() {
            synchronized (contexts) {
                return new ArrayList<>(contexts);
            }
        }

        @Override
        public float[] create(String inputData, CancellationToken cancellationToken) {
            synchronized (contexts) {
                contexts.add(GraphitiCallContext.current());
            }
            return embed(inputData);
        }

        static float[] embed(String text) {
            float[] vector = new float[DIMENSION];
            vector[0] = 0.01f;
            for (String word : words(text)) {
                vector[bucket(word)] += 1;
            }
            float sum = 0;
            for (float v : vector) {
                sum += v * v;
            }
            float norm = (float) Math.sqrt(sum);
            for (int i = 0; i < vector.length; i++) {
                vector[i] = vector[i] / norm;
            }
            return vector;
        }

        static List<String> words(String text) {
            List<String> result = new ArrayList<>();
            StringBuilder word = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.isLetterOrDigit(c)) {
                    word.append(Character.toLowerCase(c));
                } else if (word.length() > 0) {
                    result.add(word.toString());
                    word.setLength(0);
                }
            }
            if (word.length() > 0) {
                result.add(word.toString());
            }
            return result;
        }

        private static int bucket(String word) {
            int hash = (int) 2166136261L;
            for (byte b : word.getBytes(StandardCharsets.UTF_8)) {
                hash = (hash ^ (b & 0xff)) * 16777619;
            }
            return (int) (1 + (Integer.toUnsignedLong(hash) % (DIMENSION - 1)));
        }
    }

    /** A reranker that scores passages by the words they share with the query. */
    static final class WordOverlapCrossEncoder extends CrossEncoderClient {
        @Override
        public List<RankedPassage> rank(String query, List<String> passages, CancellationToken cancellationToken) {
            Set<String> queryWords = new HashSet<>(WordHashEmbedder.words(query));
            List<RankedPassage> ranked = new ArrayList<>();
            for (String p : passages) {
                int score = 0;
                for (String w : WordHashEmbedder.words(p)) {
                    if (queryWords.contains(w)) {
                        score++;
                    }
                }
                ranked.add(new RankedPassage(p, score));
            }
            ranked.sort((a, b) -> Double.compare(b.getScore(), a.getScore()));
            return ranked;
        }
    }

    static List<String> list(String... values) {
        return Collections.unmodifiableList(Arrays.asList(values));
    }
}
