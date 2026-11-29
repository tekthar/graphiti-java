// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the parameters of add_episode_bulk) (Graphiti v0.31.2), by way of
// graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.maintenance.EdgeTypeSignature;
import com.tekthar.graphiti.models.SagaNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The arguments of {@link Graphiti#addEpisodeBulk} (upstream {@code add_episode_bulk}'s parameters). Start with
 * {@link #builder(List)}; every other setting is optional.
 */
public final class AddEpisodeBulkRequest {
    private final List<RawEpisode> episodes;
    private final String groupId;
    private final Map<String, Class<?>> entityTypes;
    private final List<String> excludedEntityTypes;
    private final Map<String, Class<?>> edgeTypes;
    private final Map<EdgeTypeSignature, List<String>> edgeTypeMap;
    private final boolean strictEdgeTypes;
    private final String customExtractionInstructions;
    private final SagaReference saga;
    private final boolean useCombinedExtraction;

    private AddEpisodeBulkRequest(Builder b) {
        Objects.requireNonNull(b.episodes, "episodes");
        for (RawEpisode episode : b.episodes) {
            Objects.requireNonNull(episode, "episodes contains null");
        }
        this.episodes = Collections.unmodifiableList(new ArrayList<>(b.episodes));
        this.groupId = b.groupId;
        this.entityTypes = b.entityTypes == null ? null
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.entityTypes));
        this.excludedEntityTypes = b.excludedEntityTypes == null ? null
                : Collections.unmodifiableList(new ArrayList<>(b.excludedEntityTypes));
        this.edgeTypes = b.edgeTypes == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(b.edgeTypes));
        this.edgeTypeMap = b.edgeTypeMap == null ? null
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.edgeTypeMap));
        this.strictEdgeTypes = b.strictEdgeTypes;
        this.customExtractionInstructions = b.customExtractionInstructions;
        this.saga = b.saga;
        this.useCombinedExtraction = b.useCombinedExtraction;
    }

    /**
     * Starts a request.
     *
     * @param episodes the episodes. An episode with a {@link RawEpisode#getUuid() uuid} is read from storage and must
     *     belong to the group.
     */
    public static Builder builder(List<RawEpisode> episodes) {
        Builder b = new Builder();
        b.episodes = episodes;
        return b;
    }

    public List<RawEpisode> getEpisodes() {
        return episodes;
    }

    /** The graph partition, or {@code null} for the default group. */
    public String getGroupId() {
        return groupId;
    }

    public Map<String, Class<?>> getEntityTypes() {
        return entityTypes;
    }

    public List<String> getExcludedEntityTypes() {
        return excludedEntityTypes;
    }

    public Map<String, Class<?>> getEdgeTypes() {
        return edgeTypes;
    }

    public Map<EdgeTypeSignature, List<String>> getEdgeTypeMap() {
        return edgeTypeMap;
    }

    public boolean isStrictEdgeTypes() {
        return strictEdgeTypes;
    }

    public String getCustomExtractionInstructions() {
        return customExtractionInstructions;
    }

    public SagaReference getSaga() {
        return saga;
    }

    /** One combined entity-and-fact LLM call per episode ({@code true}, the default), or separate calls. */
    public boolean isUseCombinedExtraction() {
        return useCombinedExtraction;
    }

    /** Builds an {@link AddEpisodeBulkRequest}. */
    public static final class Builder {
        private List<RawEpisode> episodes;
        private String groupId;
        private Map<String, Class<?>> entityTypes;
        private List<String> excludedEntityTypes;
        private Map<String, Class<?>> edgeTypes;
        private Map<EdgeTypeSignature, List<String>> edgeTypeMap;
        private boolean strictEdgeTypes;
        private String customExtractionInstructions;
        private SagaReference saga;
        private boolean useCombinedExtraction = true;

        private Builder() {
        }

        /** The graph partition; {@code null} (the default) means the default group. */
        public Builder groupId(String value) {
            this.groupId = value;
            return this;
        }

        /** Custom entity types. */
        public Builder entityTypes(Map<String, Class<?>> value) {
            this.entityTypes = value;
            return this;
        }

        /** Entity types to leave out. */
        public Builder excludedEntityTypes(List<String> value) {
            this.excludedEntityTypes = value;
            return this;
        }

        /** Custom fact types. */
        public Builder edgeTypes(Map<String, Class<?>> value) {
            this.edgeTypes = value;
            return this;
        }

        /** Which fact types may join which entity types. */
        public Builder edgeTypeMap(Map<EdgeTypeSignature, List<String>> value) {
            this.edgeTypeMap = value;
            return this;
        }

        /** Discard facts that do not use one of the custom fact types. */
        public Builder strictEdgeTypes(boolean value) {
            this.strictEdgeTypes = value;
            return this;
        }

        /** Extra instructions for the extraction prompts. */
        public Builder customExtractionInstructions(String value) {
            this.customExtractionInstructions = value;
            return this;
        }

        /** The saga to add every episode to, by name, chained by reference time. */
        public Builder saga(String sagaName) {
            this.saga = sagaName == null ? null : SagaReference.of(sagaName);
            return this;
        }

        /** The saga to add every episode to, as a node. */
        public Builder saga(SagaNode sagaNode) {
            this.saga = sagaNode == null ? null : SagaReference.of(sagaNode);
            return this;
        }

        /** The saga to add every episode to. */
        public Builder saga(SagaReference value) {
            this.saga = value;
            return this;
        }

        /** One combined entity-and-fact LLM call per episode ({@code true}, the default), or separate calls. */
        public Builder useCombinedExtraction(boolean value) {
            this.useCombinedExtraction = value;
            return this;
        }

        public AddEpisodeBulkRequest build() {
            return new AddEpisodeBulkRequest(this);
        }
    }
}
