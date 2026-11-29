// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Search/EpisodeAccess.cs (a graphiti-net addition).

package com.tekthar.graphiti.search;

/** When an entity counts as visible under an {@link EpisodeAccessFilter}. */
public enum EntityVisibility {
    /** Every episode that mentions the entity is readable (the default). */
    ALL_MENTIONS_READABLE,

    /**
     * At least one episode that mentions the entity is readable. Looser: the entity's name and summary may reflect
     * episodes the caller cannot read.
     */
    ANY_MENTION_READABLE
}
