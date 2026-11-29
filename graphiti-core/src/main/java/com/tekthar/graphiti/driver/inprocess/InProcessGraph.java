// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: the record source InProcessSearch reads, extracted from graphiti-net's InMemoryStore so that
// drivers whose backend cannot search (such as Atlassian Active Objects) can run search in process.

package com.tekthar.graphiti.driver.inprocess;

import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.Collection;

/**
 * The records {@link InProcessSearch} searches: a read-only view of (part of) a graph. Records are read, never
 * changed; embeddings must be loaded for similarity search to find them. The in-memory driver's store is one;
 * {@link GraphRecords} wraps plain collections loaded from any backend.
 *
 * <p>What the view holds decides the results: full-text statistics cover every entity, fact, episode or community in
 * it (upstream's Lucene index covers every group), and breadth-first search only follows the facts and mentions in
 * it.
 */
public interface InProcessGraph {
    /** Every entity. */
    Collection<EntityNode> entities();

    /** The entity with this id, or {@code null}. */
    EntityNode entity(String uuid);

    /** Every fact. */
    Collection<EntityEdge> entityEdges();

    /** Every episode. */
    Collection<EpisodicNode> episodes();

    /** The episode with this id, or {@code null}. */
    EpisodicNode episode(String uuid);

    /** Every episode-to-entity link. */
    Collection<EpisodicEdge> episodicEdges();

    /** Every community. */
    Collection<CommunityNode> communities();

    /** The group of the node with this id, of any node type (entity, episode, community or saga), or {@code null}. */
    String nodeGroup(String uuid);
}
