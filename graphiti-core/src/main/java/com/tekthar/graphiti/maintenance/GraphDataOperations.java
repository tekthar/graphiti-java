// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/graph_data_operations.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;

/**
 * Graph-wide data operations: clearing data and fetching recent episodes as context.
 *
 * <p>Upstream sends Cypher here (or delegates to the driver's {@code graph_operations_interface}). graphiti-java has no
 * shared query language, so these delegate to the driver's operations, which implement the same queries.
 */
public final class GraphDataOperations {
    /** Upstream {@code EPISODE_WINDOW_LEN}: the default number of previous episodes fetched. */
    public static final int EPISODE_WINDOW_LEN = 3;

    private GraphDataOperations() {
    }

    /**
     * Deletes every node and edge in {@code groupIds}, or the whole graph when it is {@code null}. An empty list
     * deletes nothing, as upstream's {@code IN $group_ids}.
     */
    public static void clearData(GraphDriver driver, List<String> groupIds) {
        Objects.requireNonNull(driver, "driver");
        driver.graphOps().clearData(groupIds);
    }

    /** {@link #clearData(GraphDriver, List)} for the whole graph. */
    public static void clearData(GraphDriver driver) {
        clearData(driver, null);
    }

    /**
     * The last {@code lastN} episodes valid at or before {@code referenceTime}, oldest first.
     *
     * @param driver storage
     * @param referenceTime only episodes with {@code validAt} at or before this time
     * @param lastN how many episodes
     * @param groupIds the groups to read; {@code null} or empty reads every group
     * @param source only episodes of this source type, or {@code null}
     * @param saga only episodes in the saga with this name (in the first group id), or {@code null}
     * @return the episodes in chronological order
     */
    public static List<EpisodicNode> retrieveEpisodes(GraphDriver driver, OffsetDateTime referenceTime, int lastN,
            List<String> groupIds, EpisodeType source, String saga) {
        Objects.requireNonNull(driver, "driver");
        return driver.episodeNodeOps().retrieveEpisodes(referenceTime, lastN, groupIds, source, saga);
    }

    /** {@link #retrieveEpisodes(GraphDriver, OffsetDateTime, int, List, EpisodeType, String)} for some groups. */
    public static List<EpisodicNode> retrieveEpisodes(GraphDriver driver, OffsetDateTime referenceTime,
            List<String> groupIds) {
        return retrieveEpisodes(driver, referenceTime, EPISODE_WINDOW_LEN, groupIds, null, null);
    }
}
