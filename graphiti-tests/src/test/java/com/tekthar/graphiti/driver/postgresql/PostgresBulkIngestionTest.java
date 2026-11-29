// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/PostgresBulkIngestionTests.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.AddBulkEpisodeResults;
import com.tekthar.graphiti.AddEpisodeBulkRequest;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.Graphiti;
import com.tekthar.graphiti.RawEpisode;
import com.tekthar.graphiti.SearchOptions;
import com.tekthar.graphiti.crossencoder.CrossEncoderClient;
import com.tekthar.graphiti.crossencoder.RankedPassage;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.GenerateOptions;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.LLMClientResponse;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.testsupport.TestPostgres;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** {@link Graphiti#addEpisodeBulk} end to end on PostgreSQL, with canned model answers. */
class PostgresBulkIngestionTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String schema = TestPostgres.newSchema("t_");

    @AfterEach
    void dropSchema() {
        if (TestPostgres.skipReason() == null) {
            TestPostgres.dropSchema(schema);
        }
    }

    @Test
    void bulkIngestionSavesDeduplicatedEntitiesFactsAndMentions() {
        TestPostgres.skipIfUnavailable();
        PostgresDriver driver = new PostgresDriver(TestPostgres.dataSource(),
                PostgresGraphOptions.builder().schema(schema).embeddingDimension(8).build());
        try (Graphiti graphiti = Graphiti.builder(driver).llmClient(new CannedLlmClient())
                .embedder(new CharEmbedder()).crossEncoder(new NoCrossEncoder()).build()) {
            graphiti.buildIndicesAndConstraints().join();
            OffsetDateTime t0 = OffsetDateTime.of(2026, 3, 1, 9, 0, 0, 0, ZoneOffset.UTC);
            List<String> bulk = Collections.singletonList("bulk");

            AddBulkEpisodeResults result = graphiti.addEpisodeBulk(AddEpisodeBulkRequest.builder(Arrays.asList(
                    RawEpisode.builder("one", "Alice works at Acme.", "chat", EpisodeType.MESSAGE, t0).build(),
                    RawEpisode.builder("two", "Alice is employed at Acme.", "chat", EpisodeType.MESSAGE,
                            t0.plusMinutes(5)).build()))
                    .groupId("bulk").build()).join();

            // Both episodes name Alice and Acme: one entity each. The two facts are duplicates: one fact, both
            // episodes.
            assertEquals(Arrays.asList("Acme", "Alice"), sortedNodeNames(result.getNodes()));
            assertEquals(1, result.getEdges().size());
            EntityEdge fact = result.getEdges().get(0);
            List<String> episodeUuids = new ArrayList<>();
            for (EpisodicNode e : result.getEpisodes()) {
                episodeUuids.add(e.getUuid());
            }
            assertEquals(sorted(episodeUuids), sorted(fact.getEpisodes()));
            assertTrue(t0.isEqual(fact.getValidAt()), String.valueOf(fact.getValidAt()));

            assertEquals(Arrays.asList("Acme", "Alice"), sortedNodeNames(driver.entityNodeOps().getByGroupIds(bulk)));
            List<EntityEdge> edges = driver.entityEdgeOps().getByGroupIds(bulk);
            assertEquals(1, edges.size());
            assertEquals(fact.getUuid(), edges.get(0).getUuid());
            assertEquals(sorted(fact.getEpisodes()), sorted(edges.get(0).getEpisodes()));
            List<EpisodicNode> episodes = driver.episodeNodeOps().getByGroupIds(bulk);
            List<String> names = new ArrayList<>();
            for (EpisodicNode e : episodes) {
                names.add(e.getName());
                assertEquals(Collections.singletonList(fact.getUuid()), e.getEntityEdges());
            }
            assertEquals(Arrays.asList("one", "two"), sorted(names));
            assertEquals(4, TestPostgres.count(schema, "episodic_edges"));

            // The saved graph is searchable.
            List<EntityEdge> found = graphiti.search("Alice Acme", SearchOptions.builder().groupIds(bulk).build())
                    .join();
            assertTrue(found.stream().anyMatch(e -> e.getUuid().equals(fact.getUuid())));
        }
    }

    private static List<String> sortedNodeNames(List<EntityNode> nodes) {
        List<String> names = new ArrayList<>();
        for (EntityNode n : nodes) {
            names.add(n.getName());
        }
        return sorted(names);
    }

    private static List<String> sorted(List<String> values) {
        List<String> copy = new ArrayList<>(values);
        Collections.sort(copy);
        return copy;
    }

    /** Answers each prompt by name; the facts of both episodes are duplicates of each other. */
    private static final class CannedLlmClient extends LLMClient {
        CannedLlmClient() {
            super(LLMConfig.builder().model("canned").build());
        }

        @Override
        public JsonNode generateResponse(List<Message> messages, Class<?> responseModel, GenerateOptions options,
                CancellationToken cancellationToken) {
            String user = messages.get(messages.size() - 1).getContent();
            String promptName = options == null ? null : options.getPromptName();
            ObjectNode answer = MAPPER.createObjectNode();
            if (PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE.equals(promptName)) {
                ArrayNode entities = answer.putArray("extracted_entities");
                entities.addObject().put("name", "Alice").put("entity_type_id", 0);
                entities.addObject().put("name", "Acme").put("entity_type_id", 0);
                ObjectNode edge = answer.putArray("edges").addObject();
                edge.put("source_entity_name", "Alice").put("target_entity_name", "Acme")
                        .put("relation_type", "WORKS_AT")
                        .put("fact", user.contains("is employed at") ? "Alice is employed at Acme."
                                : "Alice works at Acme.");
                edge.putArray("episode_indices").add(0);
            } else if (PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS_BATCH.equals(promptName)) {
                answer.putArray("timestamps").addObject().put("valid_at", "2026-03-01T09:00:00Z")
                        .putNull("invalid_at");
            } else if (PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS.equals(promptName)) {
                answer.putNull("valid_at").putNull("invalid_at");
            } else if (PromptNames.DEDUPE_EDGES_RESOLVE_EDGE.equals(promptName)) {
                answer.putArray("duplicate_facts").add(0);
                answer.putArray("contradicted_facts");
            } else if (PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH.equals(promptName)) {
                answer.putArray("summaries");
            } else {
                throw new IllegalStateException("Unexpected prompt " + promptName + ".");
            }
            return answer;
        }

        @Override
        protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel,
                int maxTokens, ModelSize modelSize, String model, CancellationToken cancellationToken) {
            throw new UnsupportedOperationException();
        }
    }

    /** A small deterministic embedding from the characters of the text. */
    private static final class CharEmbedder extends EmbedderClient {
        @Override
        public float[] create(String inputData, CancellationToken cancellationToken) {
            float[] vector = new float[8];
            for (int i = 0; i < inputData.length(); i++) {
                vector[i % 8] += Character.toLowerCase(inputData.charAt(i)) % 17;
            }
            vector[0] += 1;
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
    }

    private static final class NoCrossEncoder extends CrossEncoderClient {
        @Override
        public List<RankedPassage> rank(String query, List<String> passages, CancellationToken cancellationToken) {
            List<RankedPassage> ranked = new ArrayList<>();
            for (String p : passages) {
                ranked.add(new RankedPassage(p, 0));
            }
            return ranked;
        }
    }
}
