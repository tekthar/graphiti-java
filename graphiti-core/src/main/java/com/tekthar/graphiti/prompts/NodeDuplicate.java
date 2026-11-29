// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/dedupe_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.Objects;

/** The resolution of one extracted entity. */
public final class NodeDuplicate {
    @JsonProperty(value = "id", required = true)
    @JsonPropertyDescription("integer id of the entity")
    private int id;

    @JsonProperty(value = "name", required = true)
    @JsonPropertyDescription("Name of the entity. Should be the most complete and descriptive name of the entity. Do not include any JSON formatting in the Entity name such as {}.")
    private String name;

    @JsonProperty(value = "duplicate_candidate_id", required = true)
    @JsonPropertyDescription("candidate_id of the matching EXISTING ENTITY, or -1 if no duplicate exists.")
    private int duplicateCandidateId;

    private NodeDuplicate() {
    }

    public NodeDuplicate(int id, String name, int duplicateCandidateId) {
        this.id = id;
        this.name = Objects.requireNonNull(name, "name");
        this.duplicateCandidateId = duplicateCandidateId;
    }

    /** The id of the extracted entity. */
    public int getId() {
        return id;
    }

    /** The best name for the entity. */
    public String getName() {
        return name;
    }

    /** The candidate id of the matching existing entity, or -1. */
    public int getDuplicateCandidateId() {
        return duplicateCandidateId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof NodeDuplicate)) {
            return false;
        }
        NodeDuplicate other = (NodeDuplicate) o;
        return id == other.id
                && Objects.equals(name, other.name)
                && duplicateCandidateId == other.duplicateCandidateId;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, duplicateCandidateId);
    }

    @Override
    public String toString() {
        return "NodeDuplicate{id=" + id + ", name=" + name + ", duplicateCandidateId=" + duplicateCandidateId + "}";
    }
}
