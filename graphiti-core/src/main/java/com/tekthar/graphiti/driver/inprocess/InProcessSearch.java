// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemorySearchOperations.cs (no upstream
// counterpart); split out so that any driver can search records in process.

package com.tekthar.graphiti.driver.inprocess;

import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.SearchFilters;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The search primitives of the driver contract ({@link com.tekthar.graphiti.driver.SearchOperations}) over an
 * {@link InProcessGraph}: BM25 full-text, exact cosine similarity and breadth-first traversal, with the contract's
 * group and filter rules. Results are the graph's own record objects, most relevant first; callers that hand them
 * out copy them without embeddings ({@link RecordCopies}), as {@link InProcessSearchOperations} does.
 *
 * <p>Not thread-safe by itself: the graph must not change during a call.
 */
public final class InProcessSearch {
    private final InProcessGraph graph;

    public InProcessSearch(InProcessGraph graph) {
        this.graph = Objects.requireNonNull(graph, "graph");
    }

    /** Entity full-text search on name and summary. */
    public List<EntityNode> nodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        Objects.requireNonNull(searchFilter, "searchFilter");
        return Bm25.search(query, graph.entities(), EntityNode::getUuid,
                n -> Arrays.asList(n.getName(), n.getSummary()),
                n -> FilterEvaluator.inGroups(groupIds, n.getGroupId())
                        && FilterEvaluator.matchesNode(searchFilter, n),
                limit);
    }

    /** Entity vector search on the name embedding. */
    public List<EntityNode> nodeSimilaritySearch(float[] searchVector, SearchFilters searchFilter,
            List<String> groupIds, int limit, double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        Objects.requireNonNull(searchFilter, "searchFilter");
        List<EntityNode> candidates = new ArrayList<>();
        for (EntityNode n : graph.entities()) {
            if (FilterEvaluator.inGroups(groupIds, n.getGroupId()) && FilterEvaluator.matchesNode(searchFilter, n)) {
                candidates.add(n);
            }
        }
        return VectorMath.rankBySimilarity(candidates, EntityNode::getNameEmbedding, EntityNode::getUuid,
                searchVector, minScore, limit);
    }

    /**
     * Entities at the end of a path of 1 to {@code maxDepth} hops from an origin, in the origin's group, nearest
     * first (ties by id).
     */
    public List<EntityNode> nodeBfsSearch(List<String> originUuids, SearchFilters searchFilter, int maxDepth,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(originUuids, "originUuids");
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (maxDepth < 1 || limit <= 0) {
            return new ArrayList<>();
        }

        Map<String, List<Step>> adjacency = buildAdjacency();
        Map<String, Integer> found = new HashMap<>();
        for (String origin : new LinkedHashSet<>(originUuids)) {
            String originGroup = graph.nodeGroup(origin);
            if (originGroup == null || !FilterEvaluator.inGroups(groupIds, originGroup)) {
                continue;
            }

            for (Map.Entry<String, Integer> reached : reach(adjacency, origin, maxDepth).entrySet()) {
                EntityNode node = graph.entity(reached.getKey());
                if (node == null || !node.getGroupId().equals(originGroup)
                        || !FilterEvaluator.inGroups(groupIds, node.getGroupId())
                        || !FilterEvaluator.matchesNode(searchFilter, node)) {
                    continue;
                }

                found.merge(reached.getKey(), reached.getValue(), Math::min);
            }
        }

        List<Map.Entry<String, Integer>> ordered = new ArrayList<>(found.entrySet());
        ordered.sort(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()));
        List<EntityNode> result = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : ordered) {
            if (result.size() >= limit) {
                break;
            }
            result.add(graph.entity(entry.getKey()));
        }
        return result;
    }

    /** Fact full-text search on name and fact text. */
    public List<EntityEdge> edgeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        Objects.requireNonNull(searchFilter, "searchFilter");
        return Bm25.search(query, graph.entityEdges(), EntityEdge::getUuid,
                e -> Arrays.asList(e.getName(), e.getFact()),
                e -> FilterEvaluator.inGroups(groupIds, e.getGroupId()) && matchesEdge(searchFilter, e),
                limit);
    }

    /** Fact vector search on the fact embedding, optionally only from {@code sourceNodeUuid} to {@code targetNodeUuid}. */
    public List<EntityEdge> edgeSimilaritySearch(float[] searchVector, String sourceNodeUuid, String targetNodeUuid,
            SearchFilters searchFilter, List<String> groupIds, int limit, double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        Objects.requireNonNull(searchFilter, "searchFilter");
        List<EntityEdge> candidates = new ArrayList<>();
        for (EntityEdge e : graph.entityEdges()) {
            if (FilterEvaluator.inGroups(groupIds, e.getGroupId())
                    && (sourceNodeUuid == null || e.getSourceNodeUuid().equals(sourceNodeUuid))
                    && (targetNodeUuid == null || e.getTargetNodeUuid().equals(targetNodeUuid))
                    && matchesEdge(searchFilter, e)) {
                candidates.add(e);
            }
        }
        return VectorMath.rankBySimilarity(candidates, EntityEdge::getFactEmbedding, EntityEdge::getUuid,
                searchVector, minScore, limit);
    }

    /**
     * Facts on paths of at most {@code maxDepth} hops from an origin: every fact whose source is at most
     * {@code maxDepth - 1} hops away. Nearest first (ties by id).
     */
    public List<EntityEdge> edgeBfsSearch(List<String> originUuids, int maxDepth, SearchFilters searchFilter,
            List<String> groupIds, int limit) {
        Objects.requireNonNull(originUuids, "originUuids");
        Objects.requireNonNull(searchFilter, "searchFilter");
        if (maxDepth < 1 || limit <= 0) {
            return new ArrayList<>();
        }

        Map<String, List<Step>> adjacency = buildAdjacency();
        Map<String, EntityEdge> edgesByUuid = new HashMap<>();
        for (EntityEdge edge : graph.entityEdges()) {
            edgesByUuid.put(edge.getUuid(), edge);
        }

        // A fact is on a path of at most maxDepth hops when one of its ends is within maxDepth - 1 hops.
        Map<String, Integer> found = new HashMap<>();
        for (String origin : new LinkedHashSet<>(originUuids)) {
            for (Map.Entry<String, Integer> distance : distances(adjacency, origin, maxDepth - 1).entrySet()) {
                List<Step> steps = adjacency.get(distance.getKey());
                if (steps == null) {
                    continue;
                }

                for (Step step : steps) {
                    if (step.edgeUuid != null) {
                        found.merge(step.edgeUuid, distance.getValue() + 1, Math::min);
                    }
                }
            }
        }

        List<Map.Entry<String, Integer>> ordered = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : found.entrySet()) {
            EntityEdge edge = edgesByUuid.get(entry.getKey());
            if (FilterEvaluator.inGroups(groupIds, edge.getGroupId()) && matchesEdge(searchFilter, edge)) {
                ordered.add(entry);
            }
        }
        ordered.sort(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()));
        List<EntityEdge> result = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : ordered) {
            if (result.size() >= limit) {
                break;
            }
            result.add(edgesByUuid.get(entry.getKey()));
        }
        return result;
    }

    /**
     * Episode full-text search on content, source (its stored name) and source description. As upstream, it takes
     * the filter but does not apply it.
     */
    public List<EpisodicNode> episodeFulltextSearch(String query, SearchFilters searchFilter, List<String> groupIds,
            int limit) {
        return Bm25.search(query, graph.episodes(), EpisodicNode::getUuid,
                e -> Arrays.asList(e.getContent(), e.getSource().toStorageName(), e.getSourceDescription()),
                e -> FilterEvaluator.inGroups(groupIds, e.getGroupId()),
                limit);
    }

    /** Community full-text search on name. */
    public List<CommunityNode> communityFulltextSearch(String query, List<String> groupIds, int limit) {
        return Bm25.search(query, graph.communities(), CommunityNode::getUuid,
                c -> Arrays.asList(c.getName()),
                c -> FilterEvaluator.inGroups(groupIds, c.getGroupId()),
                limit);
    }

    /** Community vector search on the name embedding. */
    public List<CommunityNode> communitySimilaritySearch(float[] searchVector, List<String> groupIds, int limit,
            double minScore) {
        Objects.requireNonNull(searchVector, "searchVector");
        List<CommunityNode> candidates = new ArrayList<>();
        for (CommunityNode c : graph.communities()) {
            if (FilterEvaluator.inGroups(groupIds, c.getGroupId())) {
                candidates.add(c);
            }
        }
        return VectorMath.rankBySimilarity(candidates, CommunityNode::getNameEmbedding, CommunityNode::getUuid,
                searchVector, minScore, limit);
    }

    /** Which of {@code candidateUuids} are joined to {@code centerNodeUuid} by a fact, in either direction. */
    public Set<String> getConnectedNodeUuids(String centerNodeUuid, List<String> candidateUuids) {
        Objects.requireNonNull(candidateUuids, "candidateUuids");
        Set<String> candidates = new HashSet<>(candidateUuids);
        Set<String> connected = new LinkedHashSet<>();
        for (EntityEdge edge : graph.entityEdges()) {
            if (edge.getSourceNodeUuid().equals(centerNodeUuid) && candidates.contains(edge.getTargetNodeUuid())) {
                connected.add(edge.getTargetNodeUuid());
            }
            if (edge.getTargetNodeUuid().equals(centerNodeUuid) && candidates.contains(edge.getSourceNodeUuid())) {
                connected.add(edge.getSourceNodeUuid());
            }
        }
        return connected;
    }

    /** Fact filters, with the fact's endpoints looked up in the graph. */
    public boolean matchesEdge(SearchFilters filters, EntityEdge edge) {
        return FilterEvaluator.matchesEdge(filters, edge, graph.entity(edge.getSourceNodeUuid()),
                graph.entity(edge.getTargetNodeUuid()));
    }

    /**
     * The traversal graph: facts from source to target, and episode-to-entity links from the episode, as upstream's
     * {@code -[:RELATES_TO|MENTIONS*1..depth]->}. {@link Step#edgeUuid} is set for facts.
     */
    private Map<String, List<Step>> buildAdjacency() {
        Map<String, List<Step>> adjacency = new HashMap<>();
        for (EntityEdge edge : graph.entityEdges()) {
            if (graph.entity(edge.getSourceNodeUuid()) == null || graph.entity(edge.getTargetNodeUuid()) == null) {
                continue;
            }
            adjacency.computeIfAbsent(edge.getSourceNodeUuid(), k -> new ArrayList<>())
                    .add(new Step(edge.getTargetNodeUuid(), edge.getUuid()));
        }

        for (EpisodicEdge edge : graph.episodicEdges()) {
            if (graph.episode(edge.getSourceNodeUuid()) != null && graph.entity(edge.getTargetNodeUuid()) != null) {
                adjacency.computeIfAbsent(edge.getSourceNodeUuid(), k -> new ArrayList<>())
                        .add(new Step(edge.getTargetNodeUuid(), null));
            }
        }
        return adjacency;
    }

    /** Hop counts from {@code origin} (0 for the origin itself) up to {@code maxDepth}. */
    private static Map<String, Integer> distances(Map<String, List<Step>> adjacency, String origin, int maxDepth) {
        Map<String, Integer> distances = new HashMap<>();
        distances.put(origin, 0);
        Deque<String> frontier = new ArrayDeque<>();
        frontier.add(origin);
        while (!frontier.isEmpty()) {
            String current = frontier.poll();
            int depth = distances.get(current);
            List<Step> steps = adjacency.get(current);
            if (depth >= maxDepth || steps == null) {
                continue;
            }
            for (Step step : steps) {
                if (!distances.containsKey(step.to)) {
                    distances.put(step.to, depth + 1);
                    frontier.add(step.to);
                }
            }
        }
        return distances;
    }

    /**
     * The nodes at the end of a path of 1 to {@code maxDepth} hops from {@code origin}, with the fewest hops. The
     * origin itself is included only when a cycle leads back to it, as in Cypher.
     */
    private static Map<String, Integer> reach(Map<String, List<Step>> adjacency, String origin, int maxDepth) {
        Map<String, Integer> reached = new HashMap<>();
        Deque<String> frontierNodes = new ArrayDeque<>();
        Deque<Integer> frontierDepths = new ArrayDeque<>();
        frontierNodes.add(origin);
        frontierDepths.add(0);
        while (!frontierNodes.isEmpty()) {
            String current = frontierNodes.poll();
            int depth = frontierDepths.poll();
            List<Step> steps = adjacency.get(current);
            if (depth >= maxDepth || steps == null) {
                continue;
            }
            for (Step step : steps) {
                if (!reached.containsKey(step.to)) {
                    reached.put(step.to, depth + 1);
                    frontierNodes.add(step.to);
                    frontierDepths.add(depth + 1);
                }
            }
        }
        return reached;
    }

    private static final class Step {
        final String to;
        final String edgeUuid;

        Step(String to, String edgeUuid) {
            this.to = to;
            this.edgeUuid = edgeUuid;
        }
    }
}
