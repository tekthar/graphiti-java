// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/MaintenanceFakes.cs.

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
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
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.ChatPromptBuilder;
import com.tekthar.graphiti.prompts.PromptLibrary;
import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.Marker;
import org.slf4j.helpers.MessageFormatter;

/** A driver wrapper whose entity operations add an attribute-value lookup. */
final class AttributeLookupDriver implements GraphDriver {
    final List<AttributeLookup> lookups = Collections.synchronizedList(new ArrayList<>());
    private final InMemoryGraphDriver inner;
    private final AttributeLookupFunction lookup;
    private final EntityNodeOperations ops;

    AttributeLookupDriver(InMemoryGraphDriver inner, AttributeLookupFunction lookup) {
        this.inner = inner;
        this.lookup = lookup;
        this.ops = new Ops(inner.entityNodeOps());
    }

    @Override
    public String getProvider() {
        return inner.getProvider();
    }

    @Override
    public EpisodeNodeOperations episodeNodeOps() {
        return inner.episodeNodeOps();
    }

    @Override
    public EntityNodeOperations entityNodeOps() {
        return ops;
    }

    @Override
    public CommunityNodeOperations communityNodeOps() {
        return inner.communityNodeOps();
    }

    @Override
    public SagaNodeOperations sagaNodeOps() {
        return inner.sagaNodeOps();
    }

    @Override
    public EpisodicEdgeOperations episodicEdgeOps() {
        return inner.episodicEdgeOps();
    }

    @Override
    public EntityEdgeOperations entityEdgeOps() {
        return inner.entityEdgeOps();
    }

    @Override
    public CommunityEdgeOperations communityEdgeOps() {
        return inner.communityEdgeOps();
    }

    @Override
    public HasEpisodeEdgeOperations hasEpisodeEdgeOps() {
        return inner.hasEpisodeEdgeOps();
    }

    @Override
    public NextEpisodeEdgeOperations nextEpisodeEdgeOps() {
        return inner.nextEpisodeEdgeOps();
    }

    @Override
    public SearchOperations searchOps() {
        return inner.searchOps();
    }

    @Override
    public GraphMaintenanceOperations graphOps() {
        return inner.graphOps();
    }

    @Override
    public void addNodesAndEdgesBulk(List<EpisodicNode> episodicNodes, List<EpisodicEdge> episodicEdges,
            List<EntityNode> entityNodes, List<EntityEdge> entityEdges) {
        inner.addNodesAndEdgesBulk(episodicNodes, episodicEdges, entityNodes, entityEdges);
    }

    private final class Ops implements EntityNodeOperations {
        private final EntityNodeOperations delegate;

        Ops(EntityNodeOperations delegate) {
            this.delegate = delegate;
        }

        @Override
        public void save(EntityNode item) {
            delegate.save(item);
        }

        @Override
        public void saveBulk(List<EntityNode> items) {
            delegate.saveBulk(items);
        }

        @Override
        public void delete(EntityNode item) {
            delegate.delete(item);
        }

        @Override
        public void deleteByUuids(List<String> uuids) {
            delegate.deleteByUuids(uuids);
        }

        @Override
        public EntityNode getByUuid(String uuid) {
            return delegate.getByUuid(uuid);
        }

        @Override
        public List<EntityNode> getByUuids(List<String> uuids) {
            return delegate.getByUuids(uuids);
        }

        @Override
        public List<EntityNode> getByGroupIds(List<String> groupIds, Integer limit, String uuidCursor) {
            return delegate.getByGroupIds(groupIds, limit, uuidCursor);
        }

        @Override
        public void deleteByGroupId(String groupId) {
            delegate.deleteByGroupId(groupId);
        }

        @Override
        public void loadEmbeddings(EntityNode node) {
            delegate.loadEmbeddings(node);
        }

        @Override
        public void loadEmbeddingsBulk(List<EntityNode> nodes) {
            delegate.loadEmbeddingsBulk(nodes);
        }

        @Override
        public List<EntityNode> getByNames(List<String> names, List<String> groupIds) {
            return delegate.getByNames(names, groupIds);
        }

        @Override
        public List<EntityNode> getByAttributeValues(String groupId, Map<String, Object> attributes,
                List<String> nodeLabels, int limit) {
            lookups.add(new AttributeLookup(groupId, attributes, nodeLabels, limit));
            return lookup.lookup(groupId, attributes, nodeLabels);
        }
    }
}
