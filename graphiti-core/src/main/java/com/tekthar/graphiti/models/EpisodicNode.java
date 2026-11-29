// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** An episode: one raw input, stored as ingested. Everything extracted points back to an episode. */
public final class EpisodicNode extends Node {
    private EpisodeType source;
    private String sourceDescription;
    private String content;
    private OffsetDateTime validAt;
    private List<String> entityEdges = new ArrayList<>();
    private Map<String, Object> episodeMetadata;

    public EpisodicNode(String name, String groupId, EpisodeType source, String sourceDescription, String content,
            OffsetDateTime validAt) {
        super(name, groupId);
        this.source = Objects.requireNonNull(source, "source");
        this.sourceDescription = Objects.requireNonNull(sourceDescription, "sourceDescription");
        this.content = Objects.requireNonNull(content, "content");
        this.validAt = Objects.requireNonNull(validAt, "validAt");
    }

    /** The kind of input. */
    public EpisodeType getSource() {
        return source;
    }

    public void setSource(EpisodeType source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    /** A description of where the input came from. */
    public String getSourceDescription() {
        return sourceDescription;
    }

    public void setSourceDescription(String sourceDescription) {
        this.sourceDescription = Objects.requireNonNull(sourceDescription, "sourceDescription");
    }

    /** The raw input. */
    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = Objects.requireNonNull(content, "content");
    }

    /** When the original input was created. Relative times in the content are read from here. */
    public OffsetDateTime getValidAt() {
        return validAt;
    }

    public void setValidAt(OffsetDateTime validAt) {
        this.validAt = Objects.requireNonNull(validAt, "validAt");
    }

    /** Ids of the facts (entity edges) this episode produced or mentioned. Mutable: the pipeline appends to it. */
    public List<String> getEntityEdges() {
        return entityEdges;
    }

    public void setEntityEdges(List<String> entityEdges) {
        this.entityEdges = new ArrayList<>(Objects.requireNonNull(entityEdges, "entityEdges"));
    }

    /** Caller-defined key-value pairs for filtering, or {@code null}. */
    public Map<String, Object> getEpisodeMetadata() {
        return episodeMetadata;
    }

    public void setEpisodeMetadata(Map<String, Object> episodeMetadata) {
        this.episodeMetadata = episodeMetadata;
    }
}
