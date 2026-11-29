// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/namespaces/edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.namespaces;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.CommunityEdgeOperations;
import com.tekthar.graphiti.driver.EntityEdgeOperations;
import com.tekthar.graphiti.driver.EpisodicEdgeOperations;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.HasEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NextEpisodeEdgeOperations;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.LLMUtils;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.NextEpisodeEdge;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/** Edge operations, accessed as {@code graphiti.getEdges()} (upstream {@code graphiti.edges}). */
public final class EdgeNamespace {
    private final EntityEdgeNamespace entity;
    private final EpisodicEdgeNamespace episodic;
    private final CommunityEdgeNamespace community;
    private final HasEpisodeEdgeNamespace hasEpisode;
    private final NextEpisodeEdgeNamespace nextEpisode;

    /**
     * Binds the namespaces to a driver. {@code Graphiti} creates one; hosts normally use {@code graphiti.getEdges()}.
     *
     * @param driver storage
     * @param embedder embeds facts on save
     * @param executor where the operations run
     */
    public EdgeNamespace(GraphDriver driver, EmbedderClient embedder, Executor executor) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(embedder, "embedder");
        this.entity = new EntityEdgeNamespace(driver.entityEdgeOps(), embedder, executor);
        this.episodic = new EpisodicEdgeNamespace(driver.episodicEdgeOps(), executor);
        this.community = new CommunityEdgeNamespace(driver.communityEdgeOps(), executor);
        this.hasEpisode = new HasEpisodeEdgeNamespace(driver.hasEpisodeEdgeOps(), executor);
        this.nextEpisode = new NextEpisodeEdgeNamespace(driver.nextEpisodeEdgeOps(), executor);
    }

    /** Facts (upstream {@code graphiti.edges.entity}). */
    public EntityEdgeNamespace getEntity() {
        return entity;
    }

    /** Episode-to-entity links (upstream {@code graphiti.edges.episodic}). */
    public EpisodicEdgeNamespace getEpisodic() {
        return episodic;
    }

    /** Community memberships (upstream {@code graphiti.edges.community}). */
    public CommunityEdgeNamespace getCommunity() {
        return community;
    }

    /** Saga-to-episode links (upstream {@code graphiti.edges.has_episode}). */
    public HasEpisodeEdgeNamespace getHasEpisode() {
        return hasEpisode;
    }

    /** Episode chain links (upstream {@code graphiti.edges.next_episode}). */
    public NextEpisodeEdgeNamespace getNextEpisode() {
        return nextEpisode;
    }

    /** Fact operations (upstream {@code EntityEdgeNamespace}). */
    public static final class EntityEdgeNamespace extends RecordNamespace<EntityEdge> {
        private final EntityEdgeOperations ops;
        private final EmbedderClient embedder;

        EntityEdgeNamespace(EntityEdgeOperations ops, EmbedderClient embedder, Executor executor) {
            super(ops, executor);
            this.ops = ops;
            this.embedder = embedder;
        }

        /** Embeds the fact before {@link #save} saves it (upstream {@code save}). */
        @Override
        void prepareSave(EntityEdge item, CancellationToken cancellationToken) {
            item.setFactEmbedding(LLMUtils.generateEmbedding(embedder, item.getFact(), cancellationToken));
        }

        /** Facts from one entity to another, that direction only (upstream {@code get_between_nodes}). */
        public CompletableFuture<List<EntityEdge>> getBetweenNodes(String sourceNodeUuid, String targetNodeUuid) {
            return getBetweenNodes(sourceNodeUuid, targetNodeUuid, null);
        }

        /** Facts from one entity to another, that direction only (upstream {@code get_between_nodes}). */
        public CompletableFuture<List<EntityEdge>> getBetweenNodes(String sourceNodeUuid, String targetNodeUuid,
                CancellationToken cancellationToken) {
            return supply(cancellationToken, token -> ops.getBetweenNodes(
                    Objects.requireNonNull(sourceNodeUuid, "sourceNodeUuid"),
                    Objects.requireNonNull(targetNodeUuid, "targetNodeUuid")));
        }

        /** Facts that start or end at an entity (upstream {@code get_by_node_uuid}). */
        public CompletableFuture<List<EntityEdge>> getByNodeUuid(String nodeUuid) {
            return getByNodeUuid(nodeUuid, null);
        }

        /** Facts that start or end at an entity (upstream {@code get_by_node_uuid}). */
        public CompletableFuture<List<EntityEdge>> getByNodeUuid(String nodeUuid,
                CancellationToken cancellationToken) {
            return supply(cancellationToken, token -> ops.getByNodeUuid(Objects.requireNonNull(nodeUuid, "nodeUuid")));
        }

        /** Loads the fact embedding (upstream {@code load_embeddings}). */
        public CompletableFuture<Void> loadEmbeddings(EntityEdge edge) {
            return loadEmbeddings(edge, null);
        }

        /** Loads the fact embedding (upstream {@code load_embeddings}). */
        public CompletableFuture<Void> loadEmbeddings(EntityEdge edge, CancellationToken cancellationToken) {
            return run(cancellationToken, token -> ops.loadEmbeddings(Objects.requireNonNull(edge, "edge")));
        }

        /** Loads each fact's embedding (upstream {@code load_embeddings_bulk}). */
        public CompletableFuture<Void> loadEmbeddingsBulk(List<EntityEdge> edges) {
            return loadEmbeddingsBulk(edges, null);
        }

        /** Loads each fact's embedding (upstream {@code load_embeddings_bulk}). */
        public CompletableFuture<Void> loadEmbeddingsBulk(List<EntityEdge> edges, CancellationToken cancellationToken) {
            return run(cancellationToken, token -> ops.loadEmbeddingsBulk(Objects.requireNonNull(edges, "edges")));
        }
    }

    /** Episode-to-entity link operations (upstream {@code EpisodicEdgeNamespace}). */
    public static final class EpisodicEdgeNamespace extends RecordNamespace<EpisodicEdge> {
        EpisodicEdgeNamespace(EpisodicEdgeOperations ops, Executor executor) {
            super(ops, executor);
        }
    }

    /** Community membership operations (upstream {@code CommunityEdgeNamespace}). */
    public static final class CommunityEdgeNamespace extends RecordNamespace<CommunityEdge> {
        CommunityEdgeNamespace(CommunityEdgeOperations ops, Executor executor) {
            super(ops, executor);
        }
    }

    /** Saga-to-episode link operations (upstream {@code HasEpisodeEdgeNamespace}). */
    public static final class HasEpisodeEdgeNamespace extends RecordNamespace<HasEpisodeEdge> {
        HasEpisodeEdgeNamespace(HasEpisodeEdgeOperations ops, Executor executor) {
            super(ops, executor);
        }
    }

    /** Episode chain link operations (upstream {@code NextEpisodeEdgeNamespace}). */
    public static final class NextEpisodeEdgeNamespace extends RecordNamespace<NextEpisodeEdge> {
        NextEpisodeEdgeNamespace(NextEpisodeEdgeOperations ops, Executor executor) {
            super(ops, executor);
        }
    }
}
