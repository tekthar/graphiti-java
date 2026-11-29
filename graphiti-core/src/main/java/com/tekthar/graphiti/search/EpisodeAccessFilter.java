// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Search/EpisodeAccess.cs (IEpisodeAccessFilter, a graphiti-net addition).

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.CancellationToken;
import java.util.Collection;
import java.util.Set;

/**
 * Decides which episodes the caller may read, so search returns only what the caller may see. Implement it over your
 * own permission store; one call checks a whole batch, so the host can answer with one query.
 *
 * <p>With a filter, search hides candidates <i>before</i> reranking and the limit, so the limit is filled from
 * visible results (graphiti-net extension; upstream has no access control). The rules:
 * <ul>
 * <li><b>Facts</b> are visible only if every episode in {@code EntityEdge.getEpisodes()} is readable. A fact with no
 * episodes is hidden.</li>
 * <li><b>Entities</b> are judged by the episodes in the entity's group that mention it (episodic edges), under
 * {@link #getEntityVisibility()}. An entity no episode mentions is hidden.</li>
 * <li><b>Episodes</b> are visible only if readable.</li>
 * <li><b>Communities</b> are never returned while a filter is set: their summaries aggregate member entities and
 * there is no cheap way to check every member, so the safe choice is to leave them out.</li>
 * </ul>
 */
public interface EpisodeAccessFilter {
    /**
     * The subset of {@code episodeUuids} the caller may read. Ids not returned are treated as unreadable.
     *
     * @param episodeUuids distinct episode ids to check
     * @param cancellationToken cancels the check
     */
    Set<String> getReadableEpisodeUuids(Collection<String> episodeUuids, CancellationToken cancellationToken);

    /**
     * How entities are judged. The default, {@link EntityVisibility#ALL_MENTIONS_READABLE}, matches the rule for facts
     * and never shows an entity whose summary may draw on an unreadable episode.
     */
    default EntityVisibility getEntityVisibility() {
        return EntityVisibility.ALL_MENTIONS_READABLE;
    }
}
