// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the parameters of add_episode) (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.maintenance.EdgeTypeSignature;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.SagaNode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The arguments of {@link Graphiti#addEpisode} (upstream {@code add_episode}'s parameters). Start with
 * {@link #builder(String, String, String, OffsetDateTime)}; every other setting is optional.
 *
 * <pre>{@code
 * AddEpisodeRequest request = AddEpisodeRequest.builder("chat-42", text, "support chat", referenceTime)
 *         .source(EpisodeType.MESSAGE)
 *         .groupId("project-a")
 *         .entityTypes(entityTypes)
 *         .build();
 * AddEpisodeResults results = graphiti.addEpisode(request).join();
 * }</pre>
 */
public final class AddEpisodeRequest {
    private final String name;
    private final String episodeBody;
    private final String sourceDescription;
    private final OffsetDateTime referenceTime;
    private final EpisodeType source;
    private final String groupId;
    private final String uuid;
    private final boolean updateCommunities;
    private final Map<String, Class<?>> entityTypes;
    private final List<String> excludedEntityTypes;
    private final List<String> previousEpisodeUuids;
    private final Map<String, Class<?>> edgeTypes;
    private final Map<EdgeTypeSignature, List<String>> edgeTypeMap;
    private final String customExtractionInstructions;
    private final SagaReference saga;
    private final String sagaPreviousEpisodeUuid;
    private final Map<String, Object> episodeMetadata;

    private AddEpisodeRequest(Builder b) {
        this.name = Objects.requireNonNull(b.name, "name");
        this.episodeBody = Objects.requireNonNull(b.episodeBody, "episodeBody");
        this.sourceDescription = Objects.requireNonNull(b.sourceDescription, "sourceDescription");
        this.referenceTime = Objects.requireNonNull(b.referenceTime, "referenceTime");
        this.source = Objects.requireNonNull(b.source, "source");
        this.groupId = b.groupId;
        this.uuid = b.uuid;
        this.updateCommunities = b.updateCommunities;
        this.entityTypes = copyMap(b.entityTypes);
        this.excludedEntityTypes = copyList(b.excludedEntityTypes);
        this.previousEpisodeUuids = copyList(b.previousEpisodeUuids);
        this.edgeTypes = copyMap(b.edgeTypes);
        this.edgeTypeMap = copyMap(b.edgeTypeMap);
        this.customExtractionInstructions = b.customExtractionInstructions;
        this.saga = b.saga;
        this.sagaPreviousEpisodeUuid = b.sagaPreviousEpisodeUuid;
        this.episodeMetadata = b.episodeMetadata == null ? null : new LinkedHashMap<>(b.episodeMetadata);
    }

    /**
     * Starts a request.
     *
     * @param name the episode's name
     * @param episodeBody the content
     * @param sourceDescription where the content came from
     * @param referenceTime when the content was created; relative times in it ("last week") are read from here
     */
    public static Builder builder(String name, String episodeBody, String sourceDescription,
            OffsetDateTime referenceTime) {
        Builder b = new Builder();
        b.name = name;
        b.episodeBody = episodeBody;
        b.sourceDescription = sourceDescription;
        b.referenceTime = referenceTime;
        return b;
    }

    /** A builder pre-filled with this request's values. */
    public Builder toBuilder() {
        Builder b = builder(name, episodeBody, sourceDescription, referenceTime);
        b.source = source;
        b.groupId = groupId;
        b.uuid = uuid;
        b.updateCommunities = updateCommunities;
        b.entityTypes = entityTypes;
        b.excludedEntityTypes = excludedEntityTypes;
        b.previousEpisodeUuids = previousEpisodeUuids;
        b.edgeTypes = edgeTypes;
        b.edgeTypeMap = edgeTypeMap;
        b.customExtractionInstructions = customExtractionInstructions;
        b.saga = saga;
        b.sagaPreviousEpisodeUuid = sagaPreviousEpisodeUuid;
        b.episodeMetadata = episodeMetadata;
        return b;
    }

    public String getName() {
        return name;
    }

    public String getEpisodeBody() {
        return episodeBody;
    }

    public String getSourceDescription() {
        return sourceDescription;
    }

    public OffsetDateTime getReferenceTime() {
        return referenceTime;
    }

    /** The kind of content; {@link EpisodeType#MESSAGE} by default, as upstream. */
    public EpisodeType getSource() {
        return source;
    }

    /** The graph partition, or {@code null} for the provider's default group. */
    public String getGroupId() {
        return groupId;
    }

    /** An existing episode to (re)process instead of creating one, or {@code null}. */
    public String getUuid() {
        return uuid;
    }

    public boolean isUpdateCommunities() {
        return updateCommunities;
    }

    /** Custom entity types, or {@code null}. */
    public Map<String, Class<?>> getEntityTypes() {
        return entityTypes;
    }

    /** Entity types to leave out, or {@code null}. */
    public List<String> getExcludedEntityTypes() {
        return excludedEntityTypes;
    }

    /** The episodes to use as context, or {@code null} for the latest ones in the group. */
    public List<String> getPreviousEpisodeUuids() {
        return previousEpisodeUuids;
    }

    /** Custom fact types, or {@code null}. */
    public Map<String, Class<?>> getEdgeTypes() {
        return edgeTypes;
    }

    /** Which fact types may join which entity types, or {@code null}. */
    public Map<EdgeTypeSignature, List<String>> getEdgeTypeMap() {
        return edgeTypeMap;
    }

    public String getCustomExtractionInstructions() {
        return customExtractionInstructions;
    }

    /** The saga to add the episode to, or {@code null}. */
    public SagaReference getSaga() {
        return saga;
    }

    public String getSagaPreviousEpisodeUuid() {
        return sagaPreviousEpisodeUuid;
    }

    /** Host data stored on the episode, or {@code null}. */
    public Map<String, Object> getEpisodeMetadata() {
        return episodeMetadata;
    }

    private static <K, V> Map<K, V> copyMap(Map<K, V> map) {
        return map == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }

    private static <T> List<T> copyList(List<T> list) {
        return list == null ? null : Collections.unmodifiableList(new ArrayList<>(list));
    }

    /** Builds an {@link AddEpisodeRequest}. */
    public static final class Builder {
        private String name;
        private String episodeBody;
        private String sourceDescription;
        private OffsetDateTime referenceTime;
        private EpisodeType source = EpisodeType.MESSAGE;
        private String groupId;
        private String uuid;
        private boolean updateCommunities;
        private Map<String, Class<?>> entityTypes;
        private List<String> excludedEntityTypes;
        private List<String> previousEpisodeUuids;
        private Map<String, Class<?>> edgeTypes;
        private Map<EdgeTypeSignature, List<String>> edgeTypeMap;
        private String customExtractionInstructions;
        private SagaReference saga;
        private String sagaPreviousEpisodeUuid;
        private Map<String, Object> episodeMetadata;

        private Builder() {
        }

        /** The kind of content; {@link EpisodeType#MESSAGE} by default. */
        public Builder source(EpisodeType value) {
            this.source = value;
            return this;
        }

        /** The graph partition; {@code null} (the default) means the provider's default group (empty). */
        public Builder groupId(String value) {
            this.groupId = value;
            return this;
        }

        /**
         * An existing episode to (re)process instead of creating one, such as
         * {@link ModelCallRefusedException#getEpisodeUuid()} after a refused model call. The stored episode (its
         * content, source and reference time) is used and the other content arguments are ignored, as upstream. It is
         * processed in its own group: the group id may be omitted, and naming another group fails with
         * {@link IllegalArgumentException} (graphiti-net; upstream would mix the two groups).
         */
        public Builder uuid(String value) {
            this.uuid = value;
            return this;
        }

        /** Also fold the episode's entities into their communities. */
        public Builder updateCommunities(boolean value) {
            this.updateCommunities = value;
            return this;
        }

        /**
         * Custom entity types: names and the classes whose fields become attributes (see {@code docs/custom-types.md}).
         * Pass an insertion-ordered map.
         */
        public Builder entityTypes(Map<String, Class<?>> value) {
            this.entityTypes = value;
            return this;
        }

        /** Entity types to leave out of the graph; may include {@code Entity}. */
        public Builder excludedEntityTypes(List<String> value) {
            this.excludedEntityTypes = value;
            return this;
        }

        /** The episodes to use as context; by default the latest ones in the group. */
        public Builder previousEpisodeUuids(List<String> value) {
            this.previousEpisodeUuids = value;
            return this;
        }

        /** Custom fact types: names and classes. */
        public Builder edgeTypes(Map<String, Class<?>> value) {
            this.edgeTypes = value;
            return this;
        }

        /**
         * Which fact types may join which entity types, keyed by (source type, target type); by default every fact type
         * between any two entities.
         */
        public Builder edgeTypeMap(Map<EdgeTypeSignature, List<String>> value) {
            this.edgeTypeMap = value;
            return this;
        }

        /** Extra instructions for the extraction prompts. */
        public Builder customExtractionInstructions(String value) {
            this.customExtractionInstructions = value;
            return this;
        }

        /** The saga to add the episode to, by name (found in the group or created). */
        public Builder saga(String sagaName) {
            this.saga = sagaName == null ? null : SagaReference.of(sagaName);
            return this;
        }

        /** The saga to add the episode to, as a node. */
        public Builder saga(SagaNode sagaNode) {
            this.saga = sagaNode == null ? null : SagaReference.of(sagaNode);
            return this;
        }

        /** The saga to add the episode to. */
        public Builder saga(SagaReference value) {
            this.saga = value;
            return this;
        }

        /**
         * The saga's previous episode, to skip looking it up; pass the previous call's episode id when adding a
         * sequence.
         */
        public Builder sagaPreviousEpisodeUuid(String value) {
            this.sagaPreviousEpisodeUuid = value;
            return this;
        }

        /**
         * Host data stored on the episode and shown to model calls through {@link GraphitiCallContext}. A graphiti-net
         * addition.
         */
        public Builder episodeMetadata(Map<String, Object> value) {
            this.episodeMetadata = value;
            return this;
        }

        public AddEpisodeRequest build() {
            return new AddEpisodeRequest(this);
        }
    }
}
