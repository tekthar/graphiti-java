// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** Response of {@code extract_edges.extract_timestamps}. */
@JsonClassDescription("Temporal bounds extracted from a fact.")
public final class EdgeTimestamps {
    @JsonProperty("valid_at")
    @JsonPropertyDescription("When the fact became true. Future-tense plans/promises use the reference time, not the future occurrence date. ISO 8601 with Z suffix (e.g., 2025-04-30T00:00:00Z)")
    @Nullable
    private String validAt;

    @JsonProperty("invalid_at")
    @JsonPropertyDescription("When the fact stopped being true. Soft deadlines are not invalid_at values. ISO 8601 with Z suffix (e.g., 2025-04-30T00:00:00Z)")
    @Nullable
    private String invalidAt;

    private EdgeTimestamps() {
    }

    public EdgeTimestamps(String validAt, String invalidAt) {
        this.validAt = validAt;
        this.invalidAt = invalidAt;
    }

    /** When the fact became true, or {@code null}. */
    public String getValidAt() {
        return validAt;
    }

    /** When the fact stopped being true, or {@code null}. */
    public String getInvalidAt() {
        return invalidAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof EdgeTimestamps)) {
            return false;
        }
        EdgeTimestamps other = (EdgeTimestamps) o;
        return Objects.equals(validAt, other.validAt)
                && Objects.equals(invalidAt, other.invalidAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(validAt, invalidAt);
    }

    @Override
    public String toString() {
        return "EdgeTimestamps{validAt=" + validAt + ", invalidAt=" + invalidAt + "}";
    }
}
