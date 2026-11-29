// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: an InProcessGraph over plain collections, for drivers that load records and search them in
// process.

package com.tekthar.graphiti.driver.inprocess;

import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.SagaNode;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An {@link InProcessGraph} over records a driver has loaded, for example from Active Objects tables. Records are
 * indexed by id (a later record with the same id wins); the collections are not copied record by record, so do not
 * change the records while searching. Any argument may be {@code null} for none.
 */
public final class GraphRecords implements InProcessGraph {
    private final Map<String, EntityNode> entities;
    private final Map<String, EntityEdge> entityEdges;
    private final Map<String, EpisodicNode> episodes;
    private final Map<String, EpisodicEdge> episodicEdges;
    private final Map<String, CommunityNode> communities;
    private final Map<String, SagaNode> sagas;

    public GraphRecords(Collection<EntityNode> entities, Collection<EntityEdge> entityEdges,
            Collection<EpisodicNode> episodes, Collection<EpisodicEdge> episodicEdges,
            Collection<CommunityNode> communities, Collection<SagaNode> sagas) {
        this.entities = index(entities, EntityNode::getUuid);
        this.entityEdges = index(entityEdges, EntityEdge::getUuid);
        this.episodes = index(episodes, EpisodicNode::getUuid);
        this.episodicEdges = index(episodicEdges, EpisodicEdge::getUuid);
        this.communities = index(communities, CommunityNode::getUuid);
        this.sagas = index(sagas, SagaNode::getUuid);
    }

    /** Entities and facts only, enough for entity and fact full-text and similarity search. */
    public static GraphRecords of(List<EntityNode> entities, List<EntityEdge> entityEdges) {
        return new GraphRecords(entities, entityEdges, null, null, null, null);
    }

    private static <T> Map<String, T> index(Collection<T> items, java.util.function.Function<T, String> uuidOf) {
        if (items == null || items.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, T> result = new LinkedHashMap<>();
        for (T item : items) {
            result.put(uuidOf.apply(item), item);
        }
        return result;
    }

    @Override
    public Collection<EntityNode> entities() {
        return Collections.unmodifiableCollection(entities.values());
    }

    @Override
    public EntityNode entity(String uuid) {
        return entities.get(uuid);
    }

    @Override
    public Collection<EntityEdge> entityEdges() {
        return Collections.unmodifiableCollection(entityEdges.values());
    }

    @Override
    public Collection<EpisodicNode> episodes() {
        return Collections.unmodifiableCollection(episodes.values());
    }

    @Override
    public EpisodicNode episode(String uuid) {
        return episodes.get(uuid);
    }

    @Override
    public Collection<EpisodicEdge> episodicEdges() {
        return Collections.unmodifiableCollection(episodicEdges.values());
    }

    @Override
    public Collection<CommunityNode> communities() {
        return Collections.unmodifiableCollection(communities.values());
    }

    @Override
    public String nodeGroup(String uuid) {
        EntityNode entity = entities.get(uuid);
        if (entity != null) {
            return entity.getGroupId();
        }
        EpisodicNode episode = episodes.get(uuid);
        if (episode != null) {
            return episode.getGroupId();
        }
        CommunityNode community = communities.get(uuid);
        if (community != null) {
            return community.getGroupId();
        }
        SagaNode saga = sagas.get(uuid);
        return saga == null ? null : saga.getGroupId();
    }
}
