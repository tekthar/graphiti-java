// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.EntityEdge;
import java.util.List;

/** Fact storage. */
public interface EntityEdgeOperations extends RecordOperations<EntityEdge> {
    /** Facts from {@code sourceNodeUuid} to {@code targetNodeUuid} (that direction only, as upstream). */
    List<EntityEdge> getBetweenNodes(String sourceNodeUuid, String targetNodeUuid);

    /** Facts that start or end at this node. */
    List<EntityEdge> getByNodeUuid(String nodeUuid);

    /**
     * Loads {@link EntityEdge#getFactEmbedding()} from storage.
     *
     * @throws com.tekthar.graphiti.EdgeNotFoundException the fact does not exist
     */
    void loadEmbeddings(EntityEdge edge);

    /** Loads fact embeddings for several facts; unknown ids are skipped. */
    void loadEmbeddingsBulk(List<EntityEdge> edges);
}
