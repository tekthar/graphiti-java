// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/InMemoryStore.cs (RecordCopies; no upstream
// counterpart).

package com.tekthar.graphiti.driver.inprocess;

import com.tekthar.graphiti.models.CommunityEdge;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.models.HasEpisodeEdge;
import com.tekthar.graphiti.models.NextEpisodeEdge;
import com.tekthar.graphiti.models.SagaNode;
import com.tekthar.graphiti.utils.DateTimeUtils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Copies records. Storing copies normalises them (timestamps to UTC, labels without duplicates, entities with the
 * {@code Entity} label, attribute values JSON-shaped); reading copies leaves embeddings out unless asked. Every copy
 * is deep, so the caller and the store never share mutable state.
 */
public final class RecordCopies {
    private RecordCopies() {
    }

    public static EpisodicNode copy(EpisodicNode node) {
        EpisodicNode copy = new EpisodicNode(node.getName(), node.getGroupId(), node.getSource(),
                node.getSourceDescription(), node.getContent(), DateTimeUtils.ensureUtc(node.getValidAt()));
        copy.setUuid(node.getUuid());
        copy.setLabels(distinct(node.getLabels()));
        copy.setCreatedAt(DateTimeUtils.ensureUtc(node.getCreatedAt()));
        copy.setEntityEdges(node.getEntityEdges());
        copy.setEpisodeMetadata(node.getEpisodeMetadata() == null ? null : copyValues(node.getEpisodeMetadata()));
        return copy;
    }

    public static EntityNode copy(EntityNode node, boolean includeEmbedding) {
        EntityNode copy = new EntityNode(node.getName(), node.getGroupId());
        copy.setUuid(node.getUuid());
        // Upstream saves every entity with the Entity label, and returns it.
        List<String> labels = new ArrayList<>(node.getLabels());
        labels.add(FilterEvaluator.ENTITY_LABEL);
        copy.setLabels(distinct(labels));
        copy.setCreatedAt(DateTimeUtils.ensureUtc(node.getCreatedAt()));
        copy.setNameEmbedding(includeEmbedding ? copyVector(node.getNameEmbedding()) : null);
        copy.setSummary(node.getSummary());
        copy.setAttributes(copyValues(node.getAttributes()));
        return copy;
    }

    public static CommunityNode copy(CommunityNode node, boolean includeEmbedding) {
        CommunityNode copy = new CommunityNode(node.getName(), node.getGroupId());
        copy.setUuid(node.getUuid());
        copy.setLabels(distinct(node.getLabels()));
        copy.setCreatedAt(DateTimeUtils.ensureUtc(node.getCreatedAt()));
        copy.setNameEmbedding(includeEmbedding ? copyVector(node.getNameEmbedding()) : null);
        copy.setSummary(node.getSummary());
        return copy;
    }

    public static SagaNode copy(SagaNode node) {
        SagaNode copy = new SagaNode(node.getName(), node.getGroupId());
        copy.setUuid(node.getUuid());
        copy.setLabels(distinct(node.getLabels()));
        copy.setCreatedAt(DateTimeUtils.ensureUtc(node.getCreatedAt()));
        copy.setSummary(node.getSummary());
        copy.setFirstEpisodeUuid(node.getFirstEpisodeUuid());
        copy.setLastEpisodeUuid(node.getLastEpisodeUuid());
        copy.setLastSummarizedAt(DateTimeUtils.ensureUtc(node.getLastSummarizedAt()));
        copy.setLastSummarizedEpisodeValidAt(DateTimeUtils.ensureUtc(node.getLastSummarizedEpisodeValidAt()));
        return copy;
    }

    public static EntityEdge copy(EntityEdge edge, boolean includeEmbedding) {
        EntityEdge copy = new EntityEdge(edge.getGroupId(), edge.getSourceNodeUuid(), edge.getTargetNodeUuid(),
                DateTimeUtils.ensureUtc(edge.getCreatedAt()), edge.getName(), edge.getFact());
        copy.setUuid(edge.getUuid());
        copy.setFactEmbedding(includeEmbedding ? copyVector(edge.getFactEmbedding()) : null);
        copy.setEpisodes(edge.getEpisodes());
        copy.setExpiredAt(DateTimeUtils.ensureUtc(edge.getExpiredAt()));
        copy.setValidAt(DateTimeUtils.ensureUtc(edge.getValidAt()));
        copy.setInvalidAt(DateTimeUtils.ensureUtc(edge.getInvalidAt()));
        copy.setReferenceTime(DateTimeUtils.ensureUtc(edge.getReferenceTime()));
        copy.setAttributes(copyValues(edge.getAttributes()));
        return copy;
    }

    public static EpisodicEdge copy(EpisodicEdge edge) {
        EpisodicEdge copy = new EpisodicEdge(edge.getGroupId(), edge.getSourceNodeUuid(), edge.getTargetNodeUuid(),
                DateTimeUtils.ensureUtc(edge.getCreatedAt()));
        copy.setUuid(edge.getUuid());
        return copy;
    }

    public static CommunityEdge copy(CommunityEdge edge) {
        CommunityEdge copy = new CommunityEdge(edge.getGroupId(), edge.getSourceNodeUuid(), edge.getTargetNodeUuid(),
                DateTimeUtils.ensureUtc(edge.getCreatedAt()));
        copy.setUuid(edge.getUuid());
        return copy;
    }

    public static HasEpisodeEdge copy(HasEpisodeEdge edge) {
        HasEpisodeEdge copy = new HasEpisodeEdge(edge.getGroupId(), edge.getSourceNodeUuid(),
                edge.getTargetNodeUuid(), DateTimeUtils.ensureUtc(edge.getCreatedAt()));
        copy.setUuid(edge.getUuid());
        return copy;
    }

    public static NextEpisodeEdge copy(NextEpisodeEdge edge) {
        NextEpisodeEdge copy = new NextEpisodeEdge(edge.getGroupId(), edge.getSourceNodeUuid(),
                edge.getTargetNodeUuid(), DateTimeUtils.ensureUtc(edge.getCreatedAt()));
        copy.setUuid(edge.getUuid());
        return copy;
    }

    /** A copy of a vector, or {@code null}. */
    public static float[] copyVector(float[] vector) {
        return vector == null ? null : vector.clone();
    }

    private static List<String> distinct(List<String> labels) {
        return new ArrayList<>(new LinkedHashSet<>(labels));
    }

    // normalize already returns a fresh deep copy, and it is idempotent on stored (normalised) values.
    private static Map<String, Object> copyValues(Map<String, Object> values) {
        Map<String, Object> normalized = JsonValues.normalize(values);
        return normalized == null ? new LinkedHashMap<>() : normalized;
    }
}
