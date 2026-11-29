// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/driver/driver.py and graphiti_core/driver/operations/*.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.models.EntityNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Entity storage. */
public interface EntityNodeOperations extends NodeOperations<EntityNode> {
    /**
     * Loads {@link EntityNode#getNameEmbedding()} from storage.
     *
     * @throws com.tekthar.graphiti.NodeNotFoundException the entity does not exist
     */
    void loadEmbeddings(EntityNode node);

    /** Loads name embeddings for several entities; unknown ids are skipped. */
    void loadEmbeddingsBulk(List<EntityNode> nodes);

    /**
     * Entities in these groups whose name equals one of {@code names} exactly. The default pages through
     * {@link #getByGroupIds}; drivers can do it in one query.
     */
    default List<EntityNode> getByNames(List<String> names, List<String> groupIds) {
        Objects.requireNonNull(names, "names");
        Objects.requireNonNull(groupIds, "groupIds");
        Set<String> nameSet = new LinkedHashSet<>();
        for (String n : names) {
            if (n != null && !n.isEmpty()) {
                nameSet.add(n);
            }
        }
        List<String> groups = new ArrayList<>();
        for (String g : new LinkedHashSet<>(groupIds)) {
            if (g != null && !g.isEmpty()) {
                groups.add(g);
            }
        }
        List<EntityNode> result = new ArrayList<>();
        if (nameSet.isEmpty() || groups.isEmpty()) {
            return result;
        }
        final int pageSize = 1000;
        String cursor = null;
        while (true) {
            List<EntityNode> page = getByGroupIds(groups, pageSize, cursor);
            for (EntityNode n : page) {
                if (nameSet.contains(n.getName())) {
                    result.add(n);
                }
            }
            if (page.size() < pageSize) {
                return result;
            }
            cursor = page.get(page.size() - 1).getUuid();
        }
    }

    /**
     * Up to {@code limit} entities in {@code groupId} whose attributes equal every given value and, if
     * {@code nodeLabels} is given, that carry all those labels (every entity carries {@code Entity}). Values compare as
     * JSON: strings exactly (case-sensitive), numbers by value ({@code 1} equals {@code 1.0}), booleans and
     * {@code null} as themselves; a missing attribute never matches. No attributes match nothing. Ordered by
     * {@code createdAt}, then {@code uuid}. Upstream's optional {@code node_get_by_attribute_values}, used to find
     * identity-property dedup candidates.
     *
     * <p>Optional, as upstream: the default throws {@link UnsupportedOperationException}, and deduplication then finds
     * identity matches only among the name and similarity candidates.
     *
     * @throws UnsupportedOperationException the backend does not support the lookup
     */
    default List<EntityNode> getByAttributeValues(String groupId, Map<String, Object> attributes,
            List<String> nodeLabels, int limit) {
        throw new UnsupportedOperationException(
                "This driver does not support looking up entities by attribute values.");
    }
}
