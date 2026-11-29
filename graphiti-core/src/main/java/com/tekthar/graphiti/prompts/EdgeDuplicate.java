// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/dedupe_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;
import java.util.Objects;

/** Response of {@code dedupe_edges.resolve_edge}. */
public final class EdgeDuplicate {
    @JsonProperty(value = "duplicate_facts", required = true)
    @JsonPropertyDescription("List of idx values of duplicate facts (only from EXISTING FACTS range). Empty list if none.")
    private List<Integer> duplicateFacts;

    @JsonProperty(value = "contradicted_facts", required = true)
    @JsonPropertyDescription("List of idx values of contradicted facts (from full idx range). Empty list if none.")
    private List<Integer> contradictedFacts;

    private EdgeDuplicate() {
    }

    public EdgeDuplicate(List<Integer> duplicateFacts, List<Integer> contradictedFacts) {
        this.duplicateFacts = List.copyOf(Objects.requireNonNull(duplicateFacts, "duplicateFacts"));
        this.contradictedFacts = List.copyOf(Objects.requireNonNull(contradictedFacts, "contradictedFacts"));
    }

    /** The idx values of duplicate facts. */
    public List<Integer> getDuplicateFacts() {
        return duplicateFacts;
    }

    /** The idx values of contradicted facts. */
    public List<Integer> getContradictedFacts() {
        return contradictedFacts;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof EdgeDuplicate)) {
            return false;
        }
        EdgeDuplicate other = (EdgeDuplicate) o;
        return Objects.equals(duplicateFacts, other.duplicateFacts)
                && Objects.equals(contradictedFacts, other.contradictedFacts);
    }

    @Override
    public int hashCode() {
        return Objects.hash(duplicateFacts, contradictedFacts);
    }

    @Override
    public String toString() {
        return "EdgeDuplicate{duplicateFacts=" + duplicateFacts + ", contradictedFacts=" + contradictedFacts + "}";
    }
}
