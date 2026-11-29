// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/PostgresDriver.cs (no upstream counterpart): EF Core becomes
// plain JDBC over a DataSource the host supplies.

package com.tekthar.graphiti.driver.postgresql;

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
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.List;
import java.util.Objects;
import javax.sql.DataSource;

/**
 * The PostgreSQL graph driver: plain JDBC over a {@link DataSource} the host supplies, with pgvector for vector search
 * and BM25 keyword ranking in SQL. No ORM and no JDBC driver dependency: the host (or the application) provides the
 * PostgreSQL JDBC driver and the connection pool.
 *
 * <pre>{@code
 * PostgresDriver driver = new PostgresDriver(dataSource, PostgresGraphOptions.builder()
 *         .schema("graphiti").embeddingDimension(1536).build());
 * driver.graphOps().buildIndicesAndConstraints(false); // or run GraphitiSchemaSql.createSchema(options) yourself
 * }</pre>
 *
 * <p>Each operation borrows a connection from the data source and closes it when done, so one driver can be shared by
 * the whole application. Writes are batched upserts ({@code INSERT ... ON CONFLICT (uuid) DO UPDATE}). Edges are
 * stored by node id without foreign keys, as in a graph database; deleting a node deletes every edge that touches it.
 * The tables are graphiti-net's, so a database can be shared with graphiti-net's PostgreSQL driver.
 */
public final class PostgresDriver implements GraphDriver {
    private final DriverCore core;
    private final PostgresNodeOperations.Episodes episodes;
    private final PostgresNodeOperations.Entities entities;
    private final PostgresNodeOperations.Communities communities;
    private final PostgresNodeOperations.Sagas sagas;
    private final PostgresRecordOperations.EpisodicEdges episodicEdges;
    private final PostgresNodeOperations.EntityEdges entityEdges;
    private final PostgresRecordOperations.CommunityEdges communityEdges;
    private final PostgresRecordOperations.HasEpisodeEdges hasEpisodeEdges;
    private final PostgresRecordOperations.NextEpisodeEdges nextEpisodeEdges;
    private final PostgresSearchOperations search;
    private final PostgresGraphMaintenanceOperations graph;

    /** Creates a driver with the default settings (schema {@code graphiti}, 1024-dimension vectors). */
    public PostgresDriver(DataSource dataSource) {
        this(dataSource, PostgresGraphOptions.DEFAULT);
    }

    /**
     * Creates a driver.
     *
     * @param dataSource where connections come from, typically the host's pool; connections are closed (returned)
     *     after each operation
     * @param options schema, table prefix, embedding dimension and search settings
     */
    public PostgresDriver(DataSource dataSource, PostgresGraphOptions options) {
        Objects.requireNonNull(dataSource, "dataSource");
        Objects.requireNonNull(options, "options");
        this.core = new DriverCore(dataSource, options);
        this.episodes = new PostgresNodeOperations.Episodes(core);
        this.entities = new PostgresNodeOperations.Entities(core);
        this.communities = new PostgresNodeOperations.Communities(core);
        this.sagas = new PostgresNodeOperations.Sagas(core);
        this.episodicEdges = new PostgresRecordOperations.EpisodicEdges(core);
        this.entityEdges = new PostgresNodeOperations.EntityEdges(core);
        this.communityEdges = new PostgresRecordOperations.CommunityEdges(core);
        this.hasEpisodeEdges = new PostgresRecordOperations.HasEpisodeEdges(core);
        this.nextEpisodeEdges = new PostgresRecordOperations.NextEpisodeEdges(core);
        this.search = new PostgresSearchOperations(core);
        this.graph = new PostgresGraphMaintenanceOperations(core);
    }

    /** The settings the driver was created with. */
    public PostgresGraphOptions getOptions() {
        return core.options();
    }

    @Override
    public String getProvider() {
        return "postgresql";
    }

    @Override
    public EpisodeNodeOperations episodeNodeOps() {
        return episodes;
    }

    @Override
    public EntityNodeOperations entityNodeOps() {
        return entities;
    }

    @Override
    public CommunityNodeOperations communityNodeOps() {
        return communities;
    }

    @Override
    public SagaNodeOperations sagaNodeOps() {
        return sagas;
    }

    @Override
    public EpisodicEdgeOperations episodicEdgeOps() {
        return episodicEdges;
    }

    @Override
    public EntityEdgeOperations entityEdgeOps() {
        return entityEdges;
    }

    @Override
    public CommunityEdgeOperations communityEdgeOps() {
        return communityEdges;
    }

    @Override
    public HasEpisodeEdgeOperations hasEpisodeEdgeOps() {
        return hasEpisodeEdges;
    }

    @Override
    public NextEpisodeEdgeOperations nextEpisodeEdgeOps() {
        return nextEpisodeEdges;
    }

    @Override
    public SearchOperations searchOps() {
        return search;
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@code buildIndicesAndConstraints} creates the {@code vector} extension, the schema, any missing tables with
     * their indexes, and the full-text statistics, and upgrades tables from older versions; with
     * {@code deleteExisting} it drops the tables first (all data is lost). It runs in one transaction under an
     * advisory lock, so several application instances may call it at start-up.
     */
    @Override
    public GraphMaintenanceOperations graphOps() {
        return graph;
    }

    /** All four lists are written in one database transaction. */
    @Override
    public void addNodesAndEdgesBulk(List<EpisodicNode> episodicNodes, List<EpisodicEdge> episodicEdges,
            List<EntityNode> entityNodes, List<EntityEdge> entityEdges) {
        Objects.requireNonNull(episodicNodes, "episodicNodes");
        Objects.requireNonNull(episodicEdges, "episodicEdges");
        Objects.requireNonNull(entityNodes, "entityNodes");
        Objects.requireNonNull(entityEdges, "entityEdges");
        core.inTransaction(connection -> {
            core.upsertEpisodes(connection, episodicNodes);
            core.upsertEntities(connection, entityNodes);
            core.upsertPlainEdges(connection, SqlNames.EPISODIC_EDGES, episodicEdges);
            core.upsertEntityEdges(connection, entityEdges);
            return null;
        });
    }

    /** Nothing to release: the data source belongs to the host. */
    @Override
    public void close() {
    }
}
