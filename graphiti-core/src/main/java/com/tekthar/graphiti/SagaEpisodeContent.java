// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/graphiti.py (the (content, valid_at, created_at) tuples of summarize_saga)
// (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import java.time.OffsetDateTime;
import java.util.Objects;

/** One saga episode as saga summarisation sees it (upstream's {@code (content, valid_at, created_at)} tuple). */
public final class SagaEpisodeContent {
    private final String content;
    private final OffsetDateTime validAt;
    private final OffsetDateTime createdAt;

    /**
     * Creates the value.
     *
     * @param content the episode text
     * @param validAt the episode's reference time; may be {@code null}
     * @param createdAt when the episode was ingested
     */
    public SagaEpisodeContent(String content, OffsetDateTime validAt, OffsetDateTime createdAt) {
        this.content = Objects.requireNonNull(content, "content");
        this.validAt = validAt;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    /** The episode text. */
    public String getContent() {
        return content;
    }

    /** The episode's reference time, or {@code null}. */
    public OffsetDateTime getValidAt() {
        return validAt;
    }

    /** When the episode was ingested. */
    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    /** A copy with other content. */
    public SagaEpisodeContent withContent(String value) {
        return new SagaEpisodeContent(value, validAt, createdAt);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SagaEpisodeContent)) {
            return false;
        }
        SagaEpisodeContent other = (SagaEpisodeContent) o;
        return content.equals(other.content) && Objects.equals(validAt, other.validAt)
                && createdAt.equals(other.createdAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(content, validAt, createdAt);
    }
}
