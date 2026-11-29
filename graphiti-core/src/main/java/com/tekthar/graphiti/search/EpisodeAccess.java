// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Search/EpisodeAccess.cs (a graphiti-net addition).

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Applies an {@link EpisodeAccessFilter} to search candidates. */
public final class EpisodeAccess {
    /**
     * How much more each search method fetches when a filter is set: {@code 2 * limit * 4} candidates instead of
     * upstream's {@code 2 * limit}, so hidden candidates rarely starve the limit. Without a filter, search fetches
     * exactly what upstream does.
     */
    public static final int CANDIDATE_MULTIPLIER = 4;

    private EpisodeAccess() {
    }

    /** The facts whose episodes are all readable, in order. */
    public static List<EntityEdge> filterEdges(EpisodeAccessFilter filter, List<EntityEdge> edges,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(edges, "edges");
        Set<String> visible = visibleEdgeUuids(filter, edges, cancellationToken);
        List<EntityEdge> result = new ArrayList<>();
        for (EntityEdge edge : edges) {
            if (visible.contains(edge.getUuid())) {
                result.add(edge);
            }
        }
        return result;
    }

    /** The episodes the caller may read, in order. */
    public static List<EpisodicNode> filterEpisodes(EpisodeAccessFilter filter, List<EpisodicNode> episodes,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(episodes, "episodes");
        List<String> uuids = new ArrayList<>(episodes.size());
        for (EpisodicNode episode : episodes) {
            uuids.add(episode.getUuid());
        }
        Set<String> readable = readable(filter, uuids, cancellationToken);
        List<EpisodicNode> result = new ArrayList<>();
        for (EpisodicNode episode : episodes) {
            if (readable.contains(episode.getUuid())) {
                result.add(episode);
            }
        }
        return result;
    }

    /**
     * The entities visible under the filter's {@link EpisodeAccessFilter#getEntityVisibility()}, in order, with the
     * readable episodes that mention each visible entity.
     */
    public static FilteredNodes filterNodes(GraphDriver driver, EpisodeAccessFilter filter, List<EntityNode> nodes,
            Integer maxCoroutines, CancellationToken cancellationToken) {
        Objects.requireNonNull(nodes, "nodes");
        Map<String, List<String>> visible = visibleNodes(driver, filter, nodes, maxCoroutines, cancellationToken);
        List<EntityNode> result = new ArrayList<>();
        for (EntityNode node : nodes) {
            if (visible.containsKey(node.getUuid())) {
                result.add(node);
            }
        }
        return new FilteredNodes(result, visible);
    }

    /** Ids of the visible facts. */
    static Set<String> visibleEdgeUuids(EpisodeAccessFilter filter, Iterable<EntityEdge> edges,
            CancellationToken cancellationToken) {
        List<EntityEdge> list = new ArrayList<>();
        List<String> episodeUuids = new ArrayList<>();
        for (EntityEdge edge : edges) {
            list.add(edge);
            episodeUuids.addAll(edge.getEpisodes());
        }
        Set<String> readable = readable(filter, episodeUuids, cancellationToken);
        Set<String> visible = new HashSet<>();
        for (EntityEdge edge : list) {
            if (!edge.getEpisodes().isEmpty() && readable.containsAll(edge.getEpisodes())) {
                visible.add(edge.getUuid());
            }
        }
        return visible;
    }

    /** Visible entity ids, each with its readable mentioning episodes. */
    static Map<String, List<String>> visibleNodes(GraphDriver driver, EpisodeAccessFilter filter,
            Iterable<EntityNode> nodes, Integer maxCoroutines, CancellationToken cancellationToken) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(filter, "filter");

        Map<String, EntityNode> distinctMap = new LinkedHashMap<>();
        for (EntityNode node : nodes) {
            distinctMap.putIfAbsent(node.getUuid(), node);
        }
        List<EntityNode> distinct = new ArrayList<>(distinctMap.values());
        Map<String, List<String>> mentions =
                SearchUtils.getMentioningEpisodeUuids(driver, distinct, maxCoroutines, cancellationToken);
        List<String> allMentions = new ArrayList<>();
        for (List<String> m : mentions.values()) {
            allMentions.addAll(m);
        }
        Set<String> readable = readable(filter, allMentions, cancellationToken);

        boolean requireAll = filter.getEntityVisibility() == EntityVisibility.ALL_MENTIONS_READABLE;
        Map<String, List<String>> visible = new LinkedHashMap<>();
        for (EntityNode node : distinct) {
            List<String> episodeUuids = mentions.get(node.getUuid());
            List<String> readableMentions = new ArrayList<>();
            for (String uuid : episodeUuids) {
                if (readable.contains(uuid)) {
                    readableMentions.add(uuid);
                }
            }
            boolean isVisible = !readableMentions.isEmpty()
                    && (!requireAll || readableMentions.size() == episodeUuids.size());
            if (isVisible) {
                visible.put(node.getUuid(), Collections.unmodifiableList(readableMentions));
            }
        }
        return visible;
    }

    private static Set<String> readable(EpisodeAccessFilter filter, Iterable<String> episodeUuids,
            CancellationToken cancellationToken) {
        Set<String> distinct = new LinkedHashSet<>();
        for (String uuid : episodeUuids) {
            distinct.add(uuid);
        }
        if (distinct.isEmpty()) {
            return new HashSet<>();
        }
        Set<String> result = filter.getReadableEpisodeUuids(Collections.unmodifiableList(new ArrayList<>(distinct)),
                CancellationToken.orNone(cancellationToken));
        return result == null ? new HashSet<String>() : result;
    }

    /** The result of {@link #filterNodes}: the visible entities and their readable mentioning episodes. */
    public static final class FilteredNodes {
        private final List<EntityNode> nodes;
        private final Map<String, List<String>> episodeUuids;

        FilteredNodes(List<EntityNode> nodes, Map<String, List<String>> episodeUuids) {
            this.nodes = Collections.unmodifiableList(nodes);
            this.episodeUuids = Collections.unmodifiableMap(episodeUuids);
        }

        /** The visible entities, in order. */
        public List<EntityNode> getNodes() {
            return nodes;
        }

        /** For each visible entity id, the readable episodes that mention it. */
        public Map<String, List<String>> getEpisodeUuids() {
            return episodeUuids;
        }
    }
}
