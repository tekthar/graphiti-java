// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/MaintenanceFakes.cs.

package com.tekthar.graphiti.maintenance;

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
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.ChatPromptBuilder;
import com.tekthar.graphiti.prompts.PromptLibrary;
import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.Marker;
import org.slf4j.helpers.MessageFormatter;

/** Test setup: an in-memory graph, the fake LLM, the fake embedder and a prompt recorder. */
final class TestHarness {
    final GraphDriver driver;
    final FakeLlmClient llm;
    final VectorEmbedder embedder = new VectorEmbedder();
    final PromptRecorder prompts = new PromptRecorder();
    final ListLogger logger = new ListLogger();
    final GraphitiClients clients;

    TestHarness() {
        this(LLMConfig.DEFAULT_MAX_TOKENS, null);
    }

    TestHarness(int maxTokens, GraphDriver driver) {
        this.driver = driver != null ? driver : new InMemoryGraphDriver();
        this.llm = new FakeLlmClient(maxTokens);
        this.clients = GraphitiClients.builder().driver(this.driver).llmClient(llm).embedder(embedder)
                .promptLibrary(prompts.library()).logger(logger.logger).build();
    }

    /** Stores entities with their name embeddings (from the fake embedder). */
    void store(EntityNode... nodes) {
        for (EntityNode node : nodes) {
            if (node.getNameEmbedding() == null) {
                node.setNameEmbedding(embedder.create(node.getName(), CancellationToken.NONE));
            }
        }
        driver.entityNodeOps().saveBulk(Arrays.asList(nodes));
        embedder.inputs.clear();
    }

    static EpisodicNode episode() {
        return episode("content", EpisodeType.MESSAGE, "group", null);
    }

    static EpisodicNode episode(String content, EpisodeType source) {
        return episode(content, source, "group", null);
    }

    static EpisodicNode episode(String content, EpisodeType source, String groupId, OffsetDateTime validAt) {
        return new EpisodicNode("episode", groupId, source, "test", content,
                validAt != null ? validAt : OffsetDateTime.now(ZoneOffset.UTC));
    }

    static EpisodicNode episodeInGroup(String groupId) {
        return episode("content", EpisodeType.MESSAGE, groupId, null);
    }

    static EntityBuilder entity(String name) {
        return new EntityBuilder(name);
    }

    /** Builds an entity with test defaults: group {@code group}, labels {@code [Entity]}, empty summary. */
    static final class EntityBuilder {
        private final EntityNode node;

        EntityBuilder(String name) {
            node = new EntityNode(name, "group");
            node.setLabels(Collections.singletonList("Entity"));
        }

        EntityBuilder group(String value) {
            node.setGroupId(value);
            return this;
        }

        EntityBuilder labels(String... values) {
            node.setLabels(Arrays.asList(values));
            return this;
        }

        EntityBuilder summary(String value) {
            node.setSummary(value);
            return this;
        }

        EntityBuilder uuid(String value) {
            node.setUuid(value);
            return this;
        }

        EntityBuilder attr(String key, Object value) {
            node.getAttributes().put(key, value);
            return this;
        }

        EntityNode build() {
            return node;
        }
    }

    static EntityNode named(String name) {
        return entity(name).build();
    }

    static EntityEdge edge(String sourceUuid, String targetUuid, String fact) {
        return new EntityEdge("group", sourceUuid, targetUuid, OffsetDateTime.now(ZoneOffset.UTC), "TEST_RELATION",
                fact);
    }
}
