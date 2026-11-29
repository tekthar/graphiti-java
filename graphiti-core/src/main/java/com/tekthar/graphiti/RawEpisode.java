// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/bulk_utils.py (RawEpisode) (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import com.tekthar.graphiti.models.EpisodeType;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** One episode for {@link Graphiti#addEpisodeBulk} (upstream {@code RawEpisode}). */
public final class RawEpisode {
    private final String name;
    private final String uuid;
    private final String content;
    private final String sourceDescription;
    private final EpisodeType source;
    private final OffsetDateTime referenceTime;
    private final Map<String, Object> episodeMetadata;

    private RawEpisode(Builder b) {
        this.name = Objects.requireNonNull(b.name, "name");
        this.uuid = b.uuid;
        this.content = Objects.requireNonNull(b.content, "content");
        this.sourceDescription = Objects.requireNonNull(b.sourceDescription, "sourceDescription");
        this.source = Objects.requireNonNull(b.source, "source");
        this.referenceTime = Objects.requireNonNull(b.referenceTime, "referenceTime");
        this.episodeMetadata = b.episodeMetadata == null ? null
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.episodeMetadata));
    }

    /**
     * Starts a raw episode.
     *
     * @param name the episode's name
     * @param content the content
     * @param sourceDescription where the content came from
     * @param source the kind of content
     * @param referenceTime when the content was created; relative times in it are read from here
     */
    public static Builder builder(String name, String content, String sourceDescription, EpisodeType source,
            OffsetDateTime referenceTime) {
        Builder b = new Builder();
        b.name = name;
        b.content = content;
        b.sourceDescription = sourceDescription;
        b.source = source;
        b.referenceTime = referenceTime;
        return b;
    }

    /** A builder pre-filled with this episode's values. */
    public Builder toBuilder() {
        return builder(name, content, sourceDescription, source, referenceTime).uuid(uuid)
                .episodeMetadata(episodeMetadata);
    }

    /** The episode's name. */
    public String getName() {
        return name;
    }

    /** An existing episode's id, to reprocess it; its stored content is used. {@code null} for a new episode. */
    public String getUuid() {
        return uuid;
    }

    /** The content. */
    public String getContent() {
        return content;
    }

    /** Where the content came from. */
    public String getSourceDescription() {
        return sourceDescription;
    }

    /** The kind of content. */
    public EpisodeType getSource() {
        return source;
    }

    /** When the content was created. */
    public OffsetDateTime getReferenceTime() {
        return referenceTime;
    }

    /**
     * Host data stored on the episode ({@link com.tekthar.graphiti.models.EpisodicNode#getEpisodeMetadata()}), or
     * {@code null}. A graphiti-net addition; upstream's {@code RawEpisode} has no such field.
     */
    public Map<String, Object> getEpisodeMetadata() {
        return episodeMetadata;
    }

    /** Builds a {@link RawEpisode}. */
    public static final class Builder {
        private String name;
        private String uuid;
        private String content;
        private String sourceDescription;
        private EpisodeType source;
        private OffsetDateTime referenceTime;
        private Map<String, Object> episodeMetadata;

        private Builder() {
        }

        /** An existing episode to reprocess; its stored content is used. */
        public Builder uuid(String value) {
            this.uuid = value;
            return this;
        }

        /** Host data stored on the episode. */
        public Builder episodeMetadata(Map<String, Object> value) {
            this.episodeMetadata = value;
            return this;
        }

        public RawEpisode build() {
            return new RawEpisode(this);
        }
    }
}
