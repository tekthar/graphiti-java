// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/eval.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** Response of {@code eval.query_expansion}. */
public final class QueryExpansion {
    @JsonProperty(value = "query", required = true)
    @JsonPropertyDescription("query optimized for database search")
    private String query;

    private QueryExpansion() {
    }

    public QueryExpansion(String query) {
        this.query = Objects.requireNonNull(query, "query");
    }

    /** The rephrased query. */
    public String getQuery() {
        return query;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof QueryExpansion)) {
            return false;
        }
        QueryExpansion other = (QueryExpansion) o;
        return Objects.equals(query, other.query);
    }

    @Override
    public int hashCode() {
        return Objects.hash(query);
    }

    @Override
    public String toString() {
        return "QueryExpansion{query=" + query + "}";
    }
}
