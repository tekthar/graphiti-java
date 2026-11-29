// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Episode storage. */
public interface EpisodeNodeOperations extends NodeOperations<EpisodicNode> {
    /** Episodes that mention this entity. */
    List<EpisodicNode> getByEntityNodeUuid(String entityNodeUuid);

    /**
     * For each entity id, the ids of the episodes that mention it (no duplicates). The default calls
     * {@link #getByEntityNodeUuid} for each distinct id; drivers can do it in one query.
     */
    default Map<String, List<String>> getEpisodeUuidsByEntityNodeUuids(List<String> entityNodeUuids) {
        Objects.requireNonNull(entityNodeUuids, "entityNodeUuids");
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (String uuid : new LinkedHashSet<>(entityNodeUuids)) {
            Set<String> episodes = new LinkedHashSet<>();
            for (EpisodicNode e : getByEntityNodeUuid(uuid)) {
                episodes.add(e.getUuid());
            }
            result.put(uuid, new ArrayList<>(episodes));
        }
        return result;
    }

    /**
     * The {@code lastN} most recent episodes valid at or before {@code referenceTime}, returned oldest first
     * (upstream sorts by {@code valid_at} descending, takes {@code last_n}, then reverses).
     *
     * @param referenceTime only episodes valid at or before this time
     * @param lastN how many episodes
     * @param groupIds restrict to these groups, or all groups if {@code null} or empty (as upstream)
     * @param source restrict to one source type, or {@code null}
     * @param saga restrict to episodes of the saga with this name in the first of {@code groupIds}, as upstream; with
     *     no group ids, nothing matches. The group ids do not further restrict the saga's episodes.
     */
    List<EpisodicNode> retrieveEpisodes(OffsetDateTime referenceTime, int lastN, List<String> groupIds,
            EpisodeType source, String saga);

    /**
     * The episodes in a saga, oldest first (by {@code createdAt}, then {@code validAt}). With {@code createdAfter},
     * only episodes created strictly after it.
     */
    List<EpisodicNode> getBySaga(String sagaUuid, OffsetDateTime createdAfter);
}
