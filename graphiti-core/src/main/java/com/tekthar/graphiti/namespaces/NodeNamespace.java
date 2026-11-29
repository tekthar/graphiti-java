// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/namespaces/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.namespaces;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.CommunityNodeOperations;
import com.tekthar.graphiti.driver.EntityNodeOperations;
import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.SagaNodeOperations;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.LLMUtils;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.SagaNode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Node operations, accessed as {@code graphiti.getNodes()} (upstream {@code graphiti.nodes}). */
public final class NodeNamespace {
    private final EntityNodeNamespace entity;
    private final EpisodeNodeNamespace episode;
    private final CommunityNodeNamespace community;
    private final SagaNodeNamespace saga;

    /**
     * Binds the namespaces to a driver. {@code Graphiti} creates one; hosts normally use {@code graphiti.getNodes()}.
     *
     * @param driver storage
     * @param embedder embeds names on save
     * @param executor where the operations run
     */
    public NodeNamespace(GraphDriver driver, EmbedderClient embedder, Executor executor) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(embedder, "embedder");
        this.entity = new EntityNodeNamespace(driver.entityNodeOps(), embedder, executor);
        this.episode = new EpisodeNodeNamespace(driver.episodeNodeOps(), executor);
        this.community = new CommunityNodeNamespace(driver.communityNodeOps(), embedder, executor);
        this.saga = new SagaNodeNamespace(driver.sagaNodeOps(), executor);
    }

    /** Entities (upstream {@code graphiti.nodes.entity}). */
    public EntityNodeNamespace getEntity() {
        return entity;
    }

    /** Episodes (upstream {@code graphiti.nodes.episode}). */
    public EpisodeNodeNamespace getEpisode() {
        return episode;
    }

    /** Communities (upstream {@code graphiti.nodes.community}). */
    public CommunityNodeNamespace getCommunity() {
        return community;
    }

    /** Sagas (upstream {@code graphiti.nodes.saga}). */
    public SagaNodeNamespace getSaga() {
        return saga;
    }

    /** Entity operations (upstream {@code EntityNodeNamespace}). */
    public static final class EntityNodeNamespace extends NodeRecordNamespace<EntityNode> {
        private final EntityNodeOperations ops;
        private final EmbedderClient embedder;

        EntityNodeNamespace(EntityNodeOperations ops, EmbedderClient embedder, Executor executor) {
            super(ops, executor);
            this.ops = ops;
            this.embedder = embedder;
        }

        /** Embeds the entity's name before {@link #save} saves it (upstream {@code save}). */
        @Override
        void prepareSave(EntityNode item, CancellationToken cancellationToken) {
            item.setNameEmbedding(LLMUtils.generateEmbedding(embedder, item.getName(), cancellationToken));
        }

        /** Loads the entity's name embedding (upstream {@code load_embeddings}). */
        public CompletableFuture<Void> loadEmbeddings(EntityNode node) {
            return loadEmbeddings(node, null);
        }

        /** Loads the entity's name embedding (upstream {@code load_embeddings}). */
        public CompletableFuture<Void> loadEmbeddings(EntityNode node, CancellationToken cancellationToken) {
            return run(cancellationToken, token -> ops.loadEmbeddings(Objects.requireNonNull(node, "node")));
        }

        /** Loads each entity's name embedding (upstream {@code load_embeddings_bulk}). */
        public CompletableFuture<Void> loadEmbeddingsBulk(List<EntityNode> nodes) {
            return loadEmbeddingsBulk(nodes, null);
        }

        /** Loads each entity's name embedding (upstream {@code load_embeddings_bulk}). */
        public CompletableFuture<Void> loadEmbeddingsBulk(List<EntityNode> nodes, CancellationToken cancellationToken) {
            return run(cancellationToken, token -> ops.loadEmbeddingsBulk(Objects.requireNonNull(nodes, "nodes")));
        }
    }

    /** Episode operations (upstream {@code EpisodeNodeNamespace}). */
    public static final class EpisodeNodeNamespace extends NodeRecordNamespace<EpisodicNode> {
        private final EpisodeNodeOperations ops;

        EpisodeNodeNamespace(EpisodeNodeOperations ops, Executor executor) {
            super(ops, executor);
            this.ops = ops;
        }

        /** The episodes that mention an entity (upstream {@code get_by_entity_node_uuid}). */
        public CompletableFuture<List<EpisodicNode>> getByEntityNodeUuid(String entityNodeUuid) {
            return getByEntityNodeUuid(entityNodeUuid, null);
        }

        /** The episodes that mention an entity (upstream {@code get_by_entity_node_uuid}). */
        public CompletableFuture<List<EpisodicNode>> getByEntityNodeUuid(String entityNodeUuid,
                CancellationToken cancellationToken) {
            return supply(cancellationToken,
                    token -> ops.getByEntityNodeUuid(Objects.requireNonNull(entityNodeUuid, "entityNodeUuid")));
        }

        /**
         * The {@code lastN} latest episodes at or before {@code referenceTime}, oldest first (upstream
         * {@code retrieve_episodes}).
         *
         * @param referenceTime only episodes valid at or before this time
         * @param lastN how many; upstream's namespace default is 3
         * @param groupIds the groups, or {@code null} for every group
         * @param source only episodes of this kind, or {@code null}
         * @param saga only episodes in the saga with this name, or {@code null}
         * @param cancellationToken cancels the call; may be {@code null}
         */
        public CompletableFuture<List<EpisodicNode>> retrieveEpisodes(OffsetDateTime referenceTime, int lastN,
                List<String> groupIds, EpisodeType source, String saga, CancellationToken cancellationToken) {
            return supply(cancellationToken, token -> ops.retrieveEpisodes(
                    Objects.requireNonNull(referenceTime, "referenceTime"), lastN, groupIds, source, saga));
        }

        /** The 3 latest episodes of any group at or before {@code referenceTime}, oldest first. */
        public CompletableFuture<List<EpisodicNode>> retrieveEpisodes(OffsetDateTime referenceTime) {
            return retrieveEpisodes(referenceTime, 3, null, null, null, null);
        }
    }

    /** Community operations (upstream {@code CommunityNodeNamespace}). */
    public static final class CommunityNodeNamespace extends NodeRecordNamespace<CommunityNode> {
        private final CommunityNodeOperations ops;
        private final EmbedderClient embedder;

        CommunityNodeNamespace(CommunityNodeOperations ops, EmbedderClient embedder, Executor executor) {
            super(ops, executor);
            this.ops = ops;
            this.embedder = embedder;
        }

        /** Embeds the community's name before {@link #save} saves it (upstream {@code save}). */
        @Override
        void prepareSave(CommunityNode item, CancellationToken cancellationToken) {
            item.setNameEmbedding(LLMUtils.generateEmbedding(embedder, item.getName(), cancellationToken));
        }

        /** Loads the community's name embedding (upstream {@code load_name_embedding}). */
        public CompletableFuture<Void> loadNameEmbedding(CommunityNode node) {
            return loadNameEmbedding(node, null);
        }

        /** Loads the community's name embedding (upstream {@code load_name_embedding}). */
        public CompletableFuture<Void> loadNameEmbedding(CommunityNode node, CancellationToken cancellationToken) {
            return run(cancellationToken, token -> ops.loadNameEmbedding(Objects.requireNonNull(node, "node")));
        }
    }

    /** Saga operations (upstream {@code SagaNodeNamespace}). */
    public static final class SagaNodeNamespace extends NodeRecordNamespace<SagaNode> {
        SagaNodeNamespace(SagaNodeOperations ops, Executor executor) {
            super(ops, executor);
        }
    }
}
