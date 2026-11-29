// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.List;

/**
 * A storage backend for the graph: in-memory, PostgreSQL over JDBC, Atlassian Active Objects and so on. Core code
 * talks only to this interface; it never sends raw queries.
 *
 * <p>Driver methods are blocking. {@code Graphiti} runs them on its executor, and the public API wraps them in
 * {@link java.util.concurrent.CompletableFuture}s, so a driver can use plain JDBC or a host's ORM directly.
 *
 * <p>Contract rules every implementation follows (the driver conformance suite checks them):
 * <ul>
 * <li>Saves are upserts keyed by {@code uuid}: saving an existing id replaces its stored fields.</li>
 * <li>Get and search methods do not load embeddings ({@code nameEmbedding}, {@code factEmbedding} stay {@code null}),
 * as upstream; call the {@code loadEmbeddings} methods when they are needed.</li>
 * <li>{@code getByUuid} throws {@link com.tekthar.graphiti.NodeNotFoundException} or
 * {@link com.tekthar.graphiti.EdgeNotFoundException} when the id does not exist, also when it belongs to another record
 * type. {@code getByUuids} skips missing ids.</li>
 * <li>{@code getByGroupIds} pages in descending {@code uuid} order: {@code uuidCursor} returns only ids that sort
 * strictly before it ({@link String#compareTo} order), and {@code limit} caps the page. An empty group list returns
 * nothing.</li>
 * <li>Deleting a node also deletes every edge of any type that touches it (upstream's {@code DETACH DELETE}).
 * Deleting a community or saga leaves its members and episodes. Unknown ids are ignored.</li>
 * <li>Every timestamp is stored and returned in UTC (offset {@code Z}) and compared as an instant.</li>
 * <li>Labels round-trip as a set (order and duplicates are not kept). Entity nodes always come back with the
 * {@code Entity} label, added if it was not saved, as upstream; drivers add or remove no other label.</li>
 * <li>Attribute and episode metadata values round-trip as JSON: what comes back serialises to the same JSON (strings,
 * numbers, booleans, {@code null}, nested maps and lists).</li>
 * <li>Edges are saved after their endpoints; what happens to an edge whose endpoint does not exist is up to the
 * backend.</li>
 * </ul>
 */
public interface GraphDriver extends AutoCloseable {
    /** A short name for the backend, such as {@code memory}, {@code postgresql} or {@code activeobjects}. */
    String getProvider();

    /** Episode storage. */
    EpisodeNodeOperations episodeNodeOps();

    /** Entity storage. */
    EntityNodeOperations entityNodeOps();

    /** Community storage. */
    CommunityNodeOperations communityNodeOps();

    /** Saga storage. */
    SagaNodeOperations sagaNodeOps();

    /** Episode-to-entity link storage. */
    EpisodicEdgeOperations episodicEdgeOps();

    /** Fact storage. */
    EntityEdgeOperations entityEdgeOps();

    /** Community membership storage. */
    CommunityEdgeOperations communityEdgeOps();

    /** Saga-to-episode link storage. */
    HasEpisodeEdgeOperations hasEpisodeEdgeOps();

    /** Episode chain storage. */
    NextEpisodeEdgeOperations nextEpisodeEdgeOps();

    /** Full-text, vector and graph search. */
    SearchOperations searchOps();

    /** Schema, clean-up and community helpers. */
    GraphMaintenanceOperations graphOps();

    /**
     * Saves an ingestion result in one transaction where the backend supports it. Ported from upstream's
     * {@code add_nodes_and_edges_bulk_tx}; embeddings must already be set on the records.
     */
    void addNodesAndEdgesBulk(List<EpisodicNode> episodicNodes, List<EpisodicEdge> episodicEdges,
            List<EntityNode> entityNodes, List<EntityEdge> entityEdges);

    /** Releases the driver's resources. The default does nothing. */
    @Override
    default void close() {
    }
}
