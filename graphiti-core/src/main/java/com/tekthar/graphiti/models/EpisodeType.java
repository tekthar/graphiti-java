// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.models;

/** The kind of raw input an episode holds. */
public enum EpisodeType {
    /** A chat message, formatted as {@code actor: content}, for example {@code user: Hello}. */
    MESSAGE("message"),
    /** A JSON object. */
    JSON("json"),
    /** Plain text. */
    TEXT("text"),
    /** A fact triple added directly, without extraction. */
    FACT_TRIPLE("fact_triple");

    private final String storageName;

    EpisodeType(String storageName) {
        this.storageName = storageName;
    }

    /** The stored name: {@code message}, {@code json}, {@code text} or {@code fact_triple}. */
    public String toStorageName() {
        return storageName;
    }

    /**
     * Parses a stored name. Names are case-sensitive, as upstream.
     *
     * @throws UnsupportedOperationException the name is not a known episode type
     */
    public static EpisodeType fromStorageName(String name) {
        for (EpisodeType type : values()) {
            if (type.storageName.equals(name)) {
                return type;
            }
        }
        throw new UnsupportedOperationException("Episode type: " + name + " not implemented");
    }
}
