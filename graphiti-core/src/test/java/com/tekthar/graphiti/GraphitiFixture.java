// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Graphiti/GraphitiFakes.cs (GraphitiFixture).

package com.tekthar.graphiti;

import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Shared test data and a Graphiti over the in-memory driver with fakes. */
final class GraphitiFixture {
    static final OffsetDateTime NOW = OffsetDateTime.of(2026, 11, 12, 12, 0, 0, 0, ZoneOffset.UTC);

    private GraphitiFixture() {
    }

    /** A Graphiti instance with its own in-memory driver and group lock. */
    static final class Env implements AutoCloseable {
        final InMemoryGraphDriver driver;
        final Graphiti graphiti;

        Env(InMemoryGraphDriver driver, Graphiti graphiti) {
            this.driver = driver;
            this.graphiti = graphiti;
        }

        @Override
        public void close() {
            graphiti.close();
        }
    }

    static Env create() {
        return create(null, null, null, null);
    }

    static Env create(LLMClient llm) {
        return create(llm, null, null, null);
    }

    static Env create(LLMClient llm, HashEmbedder embedder, GroupLock groupLock, ModelCallGate gate) {
        return create(builder(llm, embedder, groupLock, gate));
    }

    static Graphiti.Builder builder(LLMClient llm, HashEmbedder embedder, GroupLock groupLock, ModelCallGate gate) {
        return Graphiti.builder(new InMemoryGraphDriver())
                .llmClient(llm != null ? llm : new ScriptedLlmClient("{}"))
                .embedder(embedder != null ? embedder : new HashEmbedder())
                .crossEncoder(new LengthCrossEncoder())
                .groupLock(groupLock != null ? groupLock : new InProcessGroupLock())
                .modelCallGate(gate);
    }

    static Env create(Graphiti.Builder builder) {
        Graphiti graphiti = builder.build();
        return new Env((InMemoryGraphDriver) graphiti.getDriver(), graphiti);
    }

    static String newGroup() {
        return "g" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    static EpisodicNode episode(String group, String content, OffsetDateTime validAt) {
        return episode(group, content, validAt, "episode");
    }

    static EpisodicNode episode(String group, String content, OffsetDateTime validAt, String name) {
        EpisodicNode episode = new EpisodicNode(name, group, EpisodeType.MESSAGE, "conversation message", content,
                validAt);
        episode.setCreatedAt(validAt);
        return episode;
    }

    static EntityNode entity(String group, String name) {
        return entity(group, name, "");
    }

    static EntityNode entity(String group, String name, String summary) {
        EntityNode node = new EntityNode(name, group);
        node.setLabels(Arrays.asList("Entity", "Person"));
        node.setSummary(summary);
        node.setCreatedAt(NOW);
        return node;
    }

    static EntityEdge fact(String group, EntityNode source, EntityNode target, String fact, EpisodicNode... episodes) {
        EntityEdge edge = new EntityEdge(group, source.getUuid(), target.getUuid(), NOW, "RELATES_TO", fact);
        edge.setValidAt(NOW);
        List<String> uuids = new ArrayList<>();
        for (EpisodicNode e : episodes) {
            uuids.add(e.getUuid());
        }
        edge.setEpisodes(uuids);
        return edge;
    }

    static EpisodicEdge mention(EpisodicNode episode, EntityNode node) {
        return new EpisodicEdge(episode.getGroupId(), episode.getUuid(), node.getUuid(), NOW);
    }

    /**
     * Saves a hand-built graph, embedding names and facts, as upstream's tests do with
     * {@code add_nodes_and_edges_bulk}.
     */
    static void save(InMemoryGraphDriver driver, List<EpisodicNode> episodes, List<EpisodicEdge> mentions,
            List<EntityNode> nodes, List<EntityEdge> edges) {
        for (EntityNode node : nodes) {
            if (node.getNameEmbedding() == null) {
                node.setNameEmbedding(HashEmbedder.vector(node.getName()));
            }
        }
        for (EntityEdge edge : edges) {
            if (edge.getFactEmbedding() == null) {
                edge.setFactEmbedding(HashEmbedder.vector(edge.getFact()));
            }
        }
        driver.addNodesAndEdgesBulk(new ArrayList<>(episodes), new ArrayList<>(mentions), new ArrayList<>(nodes),
                new ArrayList<>(edges));
    }

    /** Waits for the future and returns the exception it failed with, checking its type. */
    static <X extends Throwable> X failure(Class<X> type, CompletableFuture<?> future) {
        try {
            future.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (!type.isInstance(cause)) {
                throw new AssertionError("Expected " + type.getName() + " but the future failed with " + cause, cause);
            }
            return type.cast(cause);
        } catch (java.util.concurrent.CancellationException e) {
            if (type.isInstance(e)) {
                return type.cast(e);
            }
            throw new AssertionError("Expected " + type.getName() + " but the future was cancelled", e);
        } catch (InterruptedException | TimeoutException e) {
            throw new AssertionError("The future did not complete", e);
        }
        throw new AssertionError("Expected " + type.getName() + " but the future succeeded");
    }

    /** Waits up to ten seconds for the future. */
    static <T> T await(CompletableFuture<T> future) {
        try {
            return future.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw new AssertionError("The future failed", e.getCause());
        } catch (InterruptedException | TimeoutException e) {
            throw new AssertionError("The future did not complete", e);
        }
    }

    /** Sleeps briefly, to let a background task make progress if it could. */
    static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @SafeVarargs
    static <T> List<T> list(T... values) {
        return new ArrayList<>(Arrays.asList(values));
    }
}
