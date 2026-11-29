// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/community_operations.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.Neighbor;
import com.tekthar.graphiti.llm.LLMUtils;
import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.prompts.PromptNames;
import com.tekthar.graphiti.prompts.Summary;
import com.tekthar.graphiti.prompts.SummaryDescription;
import com.tekthar.graphiti.utils.Concurrency;
import com.tekthar.graphiti.utils.DateTimeUtils;
import com.tekthar.graphiti.utils.TextUtils;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Communities: clusters of closely connected entities, found with label propagation over the fact graph and
 * summarised by the LLM, merging member summaries pairwise.
 */
public final class CommunityOperations {
    /**
     * Upstream {@code MAX_COMMUNITY_BUILD_CONCURRENCY}: communities summarised at once when no {@code maxCoroutines}
     * is set.
     */
    public static final int MAX_COMMUNITY_BUILD_CONCURRENCY = 10;

    private CommunityOperations() {
    }

    /** A community and its membership edges. */
    public static final class BuiltCommunity {
        private final CommunityNode community;
        private final List<CommunityEdge> edges;

        public BuiltCommunity(CommunityNode community, List<CommunityEdge> edges) {
            this.community = community;
            this.edges = edges;
        }

        /** The community (without a name embedding). */
        public CommunityNode getCommunity() {
            return community;
        }

        /** Its membership edges. */
        public List<CommunityEdge> getEdges() {
            return edges;
        }
    }

    /** Communities and their membership edges. */
    public static final class Communities {
        private final List<CommunityNode> communities;
        private final List<CommunityEdge> edges;

        public Communities(List<CommunityNode> communities, List<CommunityEdge> edges) {
            this.communities = communities;
            this.edges = edges;
        }

        /** The communities. */
        public List<CommunityNode> getCommunities() {
            return communities;
        }

        /** The membership edges. */
        public List<CommunityEdge> getEdges() {
            return edges;
        }
    }

    /** The community an entity belongs to, and whether the entity still has to be added to it. */
    public static final class EntityCommunity {
        private final CommunityNode community;
        private final boolean isNew;

        public EntityCommunity(CommunityNode community, boolean isNew) {
            this.community = community;
            this.isNew = isNew;
        }

        /** The community, or {@code null} if there is none. */
        public CommunityNode getCommunity() {
            return community;
        }

        /** Whether the entity still has to be added to the community. */
        public boolean isNew() {
            return isNew;
        }
    }

    /**
     * Clusters the entities of each group (upstream {@code get_community_clusters}): label propagation over the
     * driver's entity projection. Clusters never span groups.
     *
     * @param driver the graph driver
     * @param groupIds the groups to cluster; {@code null} means every group that has entities
     * @param maxCoroutines concurrency limit for loading the clusters' entities; {@code null} for the default
     * @param cancellationToken cancels the call
     * @return the clusters, each a list of entities
     */
    public static List<List<EntityNode>> getCommunityClusters(GraphDriver driver, List<String> groupIds,
            Integer maxCoroutines, CancellationToken cancellationToken) {
        Objects.requireNonNull(driver, "driver");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        List<String> groups = groupIds != null ? groupIds : driver.graphOps().getEntityGroupIds();
        List<List<EntityNode>> communityClusters = new ArrayList<>();
        for (String groupId : groups) {
            token.throwIfCancellationRequested();
            Map<String, List<Neighbor>> projection = driver.graphOps().getEntityProjection(groupId);
            List<List<String>> clusterUuids = labelPropagation(projection);
            List<Supplier<List<EntityNode>>> loads = new ArrayList<>();
            for (List<String> cluster : clusterUuids) {
                loads.add(() -> driver.entityNodeOps().getByUuids(cluster));
            }
            communityClusters.addAll(Concurrency.semaphoreGather(loads, maxCoroutines, token));
        }
        return communityClusters;
    }

    /**
     * Label propagation community detection, as upstream's {@code label_propagation}: every node starts in its own
     * community; each round, every node takes the community with the largest total edge count among its neighbours
     * (ties go to the higher community number); a node whose best candidate has a count of 1 or less keeps the higher
     * of that candidate and its current community. Stops when a round changes nothing.
     *
     * <p>The rounds update synchronously, as upstream, which can oscillate: two entities joined by two facts swap
     * communities forever, and upstream never returns. graphiti-net (and so graphiti-java) stops when a round repeats
     * an earlier assignment and uses the last assignment; on graphs where upstream terminates, the result is the same.
     *
     * @param projection each node's neighbours and the number of facts joining them, in a stable order
     * @return the clusters of node ids
     */
    public static List<List<String>> labelPropagation(Map<String, List<Neighbor>> projection) {
        Objects.requireNonNull(projection, "projection");
        List<String> keys = new ArrayList<>(projection.keySet());
        Map<String, Integer> communityMap = new HashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            communityMap.put(keys.get(i), i);
        }

        Set<String> seen = new HashSet<>();
        seen.add(signature(keys, communityMap));
        while (true) {
            boolean noChange = true;
            Map<String, Integer> newCommunityMap = new HashMap<>();
            for (String uuid : keys) {
                List<Neighbor> neighbors = projection.get(uuid);
                int currentCommunity = communityMap.get(uuid);

                Map<Integer, Integer> candidates = new LinkedHashMap<>();
                for (Neighbor neighbor : neighbors) {
                    int community = communityMap.get(neighbor.getNodeUuid());
                    candidates.merge(community, neighbor.getEdgeCount(), Integer::sum);
                }

                int candidateRank = 0;
                int communityCandidate = -1;
                boolean first = true;
                for (Map.Entry<Integer, Integer> pair : candidates.entrySet()) {
                    int count = pair.getValue();
                    int community = pair.getKey();
                    if (first || count > candidateRank || (count == candidateRank && community > communityCandidate)) {
                        candidateRank = count;
                        communityCandidate = community;
                        first = false;
                    }
                }

                int newCommunity = communityCandidate != -1 && candidateRank > 1 ? communityCandidate
                        : Math.max(communityCandidate, currentCommunity);
                newCommunityMap.put(uuid, newCommunity);
                if (newCommunity != currentCommunity) {
                    noChange = false;
                }
            }
            if (noChange) {
                break;
            }
            communityMap = newCommunityMap;
            if (!seen.add(signature(keys, communityMap))) {
                // A cycle (upstream loops forever here).
                break;
            }
        }

        Map<Integer, List<String>> clusters = new LinkedHashMap<>();
        for (String uuid : keys) {
            clusters.computeIfAbsent(communityMap.get(uuid), k -> new ArrayList<>()).add(uuid);
        }
        return new ArrayList<>(clusters.values());
    }

    /**
     * Merges two summaries into one with the LLM (upstream {@code summarize_pair}), cut to
     * {@link TextUtils#MAX_SUMMARY_CHARS} at a sentence end.
     */
    public static String summarizePair(GraphitiClients clients, String left, String right,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        List<Map<String, Object>> summaries = new ArrayList<>();
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("summary", left);
        summaries.add(l);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("summary", right);
        summaries.add(r);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("node_summaries", summaries);
        JsonNode response = clients.completePrompt(PromptNames.SUMMARIZE_NODES_SUMMARIZE_PAIR, context, Summary.class,
                null, null, null, false, cancellationToken);
        return TextUtils.truncateAtSentence(getString(response, "summary"), TextUtils.MAX_SUMMARY_CHARS);
    }

    /**
     * A one-sentence description of a community summary, used as the community's name (upstream
     * {@code generate_summary_description}).
     */
    public static String generateSummaryDescription(GraphitiClients clients, String summary,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("summary", summary);
        JsonNode response = clients.completePrompt(PromptNames.SUMMARIZE_NODES_SUMMARY_DESCRIPTION, context,
                SummaryDescription.class, null, null, null, false, cancellationToken);
        return getString(response, "description");
    }

    /**
     * Builds one community from a cluster (upstream {@code build_community}): merges the members' summaries pairwise
     * until one is left, names it, and links the community to each member.
     *
     * @param clients the LLM, prompts and routes
     * @param communityCluster the members; at least one
     * @param maxCoroutines concurrency limit for the pairwise summaries; {@code null} for the default
     * @param cancellationToken cancels the call
     * @return the community (without a name embedding) and its membership edges, not saved
     */
    public static BuiltCommunity buildCommunity(GraphitiClients clients, List<EntityNode> communityCluster,
            Integer maxCoroutines, CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(communityCluster, "communityCluster");
        CancellationToken token = CancellationToken.orNone(cancellationToken);

        List<String> summaries = new ArrayList<>();
        for (EntityNode entity : communityCluster) {
            summaries.add(entity.getSummary());
        }
        int length = summaries.size();
        while (length > 1) {
            String oddOneOut = null;
            if (length % 2 == 1) {
                oddOneOut = summaries.remove(summaries.size() - 1);
                length--;
            }
            int half = length / 2;
            List<Supplier<String>> pairs = new ArrayList<>();
            for (int i = 0; i < half; i++) {
                String left = summaries.get(i);
                String right = summaries.get(half + i);
                pairs.add(() -> summarizePair(clients, left, right, token));
            }
            List<String> newSummaries = new ArrayList<>(Concurrency.semaphoreGather(pairs, maxCoroutines, token));
            if (oddOneOut != null) {
                newSummaries.add(oddOneOut);
            }
            summaries = newSummaries;
            length = summaries.size();
        }

        String summary = TextUtils.truncateAtSentence(summaries.get(0), TextUtils.MAX_SUMMARY_CHARS);
        String name = generateSummaryDescription(clients, summary, token);
        OffsetDateTime now = DateTimeUtils.utcNow();
        CommunityNode communityNode = new CommunityNode(name, communityCluster.get(0).getGroupId());
        communityNode.setLabels(Collections.singletonList("Community"));
        communityNode.setCreatedAt(now);
        communityNode.setSummary(summary);
        List<CommunityEdge> communityEdges = EdgeOperations.buildCommunityEdges(communityCluster, communityNode, now);
        return new BuiltCommunity(communityNode, communityEdges);
    }

    /**
     * Clusters the groups' entities and builds a community for each cluster (upstream {@code build_communities}).
     * Nothing is saved.
     *
     * @param clients the driver, LLM, prompts and routes
     * @param groupIds the groups; {@code null} means every group
     * @param maxCoroutines concurrency limit; when {@code null}, at most {@link #MAX_COMMUNITY_BUILD_CONCURRENCY}
     *     communities are built at once, as upstream
     * @param cancellationToken cancels the call
     */
    public static Communities buildCommunities(GraphitiClients clients, List<String> groupIds, Integer maxCoroutines,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        List<List<EntityNode>> clusters = getCommunityClusters(clients.getDriver(), groupIds, maxCoroutines, token);

        List<Supplier<BuiltCommunity>> builds = new ArrayList<>();
        for (List<EntityNode> cluster : clusters) {
            builds.add(() -> buildCommunity(clients, cluster, maxCoroutines, token));
        }
        List<BuiltCommunity> communities = Concurrency.semaphoreGather(builds,
                maxCoroutines != null ? maxCoroutines : MAX_COMMUNITY_BUILD_CONCURRENCY, token);

        List<CommunityNode> communityNodes = new ArrayList<>();
        List<CommunityEdge> communityEdges = new ArrayList<>();
        for (BuiltCommunity built : communities) {
            communityNodes.add(built.getCommunity());
            communityEdges.addAll(built.getEdges());
        }
        return new Communities(communityNodes, communityEdges);
    }

    /**
     * Deletes the communities, and their membership edges, of these groups; {@code null} or an empty list deletes
     * every community (upstream {@code remove_communities}).
     */
    public static void removeCommunities(GraphDriver driver, List<String> groupIds) {
        Objects.requireNonNull(driver, "driver");
        driver.graphOps().removeCommunities(groupIds);
    }

    /**
     * The community an entity belongs to (upstream {@code determine_entity_community}): its existing community, or
     * else the community most of its neighbours belong to.
     *
     * @return the community, or {@code null} if there is none; and whether the entity still has to be added to it
     */
    public static EntityCommunity determineEntityCommunity(GraphDriver driver, EntityNode entity) {
        Objects.requireNonNull(driver, "driver");
        Objects.requireNonNull(entity, "entity");
        List<CommunityNode> existing = driver.graphOps().getCommunitiesByNodes(Collections.singletonList(entity));
        if (!existing.isEmpty()) {
            return new EntityCommunity(existing.get(0), false);
        }

        List<CommunityNode> communities = driver.graphOps().getNeighborCommunities(entity.getUuid());
        Map<String, Integer> communityMap = new LinkedHashMap<>();
        for (CommunityNode community : communities) {
            communityMap.merge(community.getUuid(), 1, Integer::sum);
        }
        String communityUuid = null;
        int maxCount = 0;
        for (Map.Entry<String, Integer> entry : communityMap.entrySet()) {
            if (entry.getValue() > maxCount) {
                communityUuid = entry.getKey();
                maxCount = entry.getValue();
            }
        }
        if (maxCount == 0) {
            return new EntityCommunity(null, false);
        }
        for (CommunityNode community : communities) {
            if (community.getUuid().equals(communityUuid)) {
                return new EntityCommunity(community, true);
            }
        }
        return new EntityCommunity(null, false);
    }

    /**
     * Folds an entity into its community (upstream {@code update_community}): merges the entity's summary into the
     * community's, renames it, links the entity if it is new to the community, re-embeds the name and saves.
     *
     * @return the updated community (none if the entity has no community) and the new membership edge, if any
     */
    public static Communities updateCommunity(GraphitiClients clients, EntityNode entity,
            CancellationToken cancellationToken) {
        Objects.requireNonNull(clients, "clients");
        Objects.requireNonNull(entity, "entity");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        GraphDriver driver = clients.getDriver();

        EntityCommunity determined = determineEntityCommunity(driver, entity);
        CommunityNode community = determined.getCommunity();
        if (community == null) {
            return new Communities(new ArrayList<>(), new ArrayList<>());
        }

        String newSummary = summarizePair(clients, entity.getSummary(), community.getSummary(), token);
        String newName = generateSummaryDescription(clients, newSummary, token);
        community.setSummary(newSummary);
        community.setName(newName);

        List<CommunityEdge> communityEdges = new ArrayList<>();
        if (determined.isNew()) {
            CommunityEdge communityEdge = EdgeOperations.buildCommunityEdges(Collections.singletonList(entity),
                    community, DateTimeUtils.utcNow()).get(0);
            driver.communityEdgeOps().save(communityEdge);
            communityEdges.add(communityEdge);
        }

        community.setNameEmbedding(LLMUtils.generateEmbedding(clients.getEmbedder(), community.getName(), token));
        driver.communityNodeOps().save(community);

        List<CommunityNode> result = new ArrayList<>();
        result.add(community);
        return new Communities(result, communityEdges);
    }

    private static String signature(List<String> keys, Map<String, Integer> communityMap) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(communityMap.get(keys.get(i)));
        }
        return sb.toString();
    }

    // llm_response.get(key, '').
    private static String getString(JsonNode response, String key) {
        if (response != null && response.isObject()) {
            JsonNode value = response.get(key);
            if (value != null && value.isTextual()) {
                return value.textValue();
            }
        }
        return "";
    }
}
