// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/EdgeTestFakes.cs.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.driver.CommunityEdgeOperations;
import com.tekthar.graphiti.driver.CommunityNodeOperations;
import com.tekthar.graphiti.driver.EntityEdgeOperations;
import com.tekthar.graphiti.driver.EntityNodeOperations;
import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.driver.EpisodicEdgeOperations;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.HasEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NextEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.SagaNodeOperations;
import com.tekthar.graphiti.driver.SearchOperations;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.GenerateOptions;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.LLMClientResponse;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Builders shared by the edge tests. */
final class EdgeTestData {
    static final String NO_DUPLICATES = "{\"duplicate_facts\": [], \"contradicted_facts\": []}";
    static final String NO_TIMESTAMPS = "{\"valid_at\": null, \"invalid_at\": null}";
    static final Map<EdgeTypeSignature, List<String>> EMPTY_MAP = Collections.emptyMap();
    static final Map<String, Class<?>> NO_TYPES = Collections.emptyMap();

    private EdgeTestData() {
    }

    /** The clients, fake LLM, recording driver and fake embedder of one test. */
    static final class Setup {
        final GraphitiClients clients;
        final FakeLlmClient llm;
        final RecordingDriver driver;
        final FakeEmbedder embedder;

        Setup(GraphitiClients clients, FakeLlmClient llm, RecordingDriver driver, FakeEmbedder embedder) {
            this.clients = clients;
            this.llm = llm;
            this.driver = driver;
            this.embedder = embedder;
        }
    }

    static Setup clients() {
        FakeLlmClient llm = new FakeLlmClient();
        RecordingDriver driver = new RecordingDriver();
        FakeEmbedder embedder = new FakeEmbedder();
        GraphitiClients clients = GraphitiClients.builder().driver(driver).llmClient(llm).embedder(embedder).build();
        return new Setup(clients, llm, driver, embedder);
    }

    /** A fact builder with upstream test defaults: name {@code test_edge}, group {@code group_1}. */
    static EdgeBuilder edge(String source, String target, String fact) {
        return new EdgeBuilder(source, target, fact);
    }

    static final class EdgeBuilder {
        private final EntityEdge edge;

        EdgeBuilder(String source, String target, String fact) {
            edge = new EntityEdge("group_1", source, target, OffsetDateTime.now(java.time.ZoneOffset.UTC), "test_edge",
                    fact);
            edge.setUuid(UUID.randomUUID().toString());
        }

        EdgeBuilder name(String value) {
            edge.setName(value);
            return this;
        }

        EdgeBuilder group(String value) {
            edge.setGroupId(value);
            return this;
        }

        EdgeBuilder uuid(String value) {
            edge.setUuid(value);
            return this;
        }

        EdgeBuilder episodes(String... values) {
            edge.setEpisodes(new ArrayList<>(Arrays.asList(values)));
            return this;
        }

        EdgeBuilder createdAt(OffsetDateTime value) {
            edge.setCreatedAt(value);
            return this;
        }

        EdgeBuilder validAt(OffsetDateTime value) {
            edge.setValidAt(value);
            return this;
        }

        EdgeBuilder invalidAt(OffsetDateTime value) {
            edge.setInvalidAt(value);
            return this;
        }

        EdgeBuilder attr(String key, Object value) {
            edge.getAttributes().put(key, value);
            return this;
        }

        EntityEdge build() {
            return edge;
        }
    }

    static EntityEdge simpleEdge(String source, String target, String fact) {
        return edge(source, target, fact).build();
    }

    static EpisodicNode episode() {
        return episode("episode_uuid", "Episode content", null, "group_1");
    }

    static EpisodicNode episode(String uuid) {
        return episode(uuid, "Episode content", null, "group_1");
    }

    static EpisodicNode episode(String uuid, String content) {
        return episode(uuid, content, null, "group_1");
    }

    static EpisodicNode episode(String uuid, String content, OffsetDateTime validAt) {
        return episode(uuid, content, validAt, "group_1");
    }

    static EpisodicNode episode(String uuid, String content, OffsetDateTime validAt, String groupId) {
        EpisodicNode episode = new EpisodicNode("Episode", groupId, EpisodeType.MESSAGE, "desc", content,
                validAt != null ? validAt : OffsetDateTime.now(java.time.ZoneOffset.UTC));
        episode.setUuid(uuid);
        return episode;
    }

    static EntityNode node(String uuid, String name, String... labels) {
        EntityNode node = new EntityNode(name, "group_1");
        node.setUuid(uuid);
        node.setLabels(labels.length == 0 ? Collections.singletonList("Entity") : Arrays.asList(labels));
        return node;
    }

    static Map<EdgeTypeSignature, List<String>> map(Object... entries) {
        Map<EdgeTypeSignature, List<String>> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 3) {
            String source = (String) entries[i];
            String target = (String) entries[i + 1];
            Object names = entries[i + 2];
            map.put(EdgeTypeSignature.of(source, target),
                    names instanceof String ? Collections.singletonList((String) names) : castList(names));
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private static List<String> castList(Object names) {
        return (List<String>) names;
    }

    static Map<String, Class<?>> types(Object... entries) {
        Map<String, Class<?>> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put((String) entries[i], (Class<?>) entries[i + 1]);
        }
        return map;
    }
}
