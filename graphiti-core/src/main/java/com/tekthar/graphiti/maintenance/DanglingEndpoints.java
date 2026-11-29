// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/dangling_endpoints.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.prompts.PythonText;
import com.tekthar.graphiti.utils.DateTimeUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Keeps facts whose endpoints the LLM did not list as entities. */
public final class DanglingEndpoints {
    private DanglingEndpoints() {
    }

    /**
     * Returns the entity named {@code name} from {@code nameToNode} (by normalised name), or creates one, adds it to
     * {@code nodes} and {@code nameToNode}, and returns it.
     */
    public static EntityNode materializeDanglingEndpointNode(String name, String groupId,
            Map<String, EntityNode> nameToNode, List<EntityNode> nodes) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(nameToNode, "nameToNode");
        Objects.requireNonNull(nodes, "nodes");
        String normalized = DedupHelpers.normalizeStringExact(name);
        EntityNode existing = nameToNode.get(normalized);
        if (existing != null) {
            return existing;
        }
        EntityNode node = new EntityNode(PythonText.strip(name), groupId);
        node.setLabels(Collections.singletonList(DedupHelpers.ENTITY_BASE_LABEL));
        node.setSummary("");
        node.setCreatedAt(DateTimeUtils.utcNow());
        nodes.add(node);
        nameToNode.put(normalized, node);
        return node;
    }

    /**
     * Drops materialised nodes that no kept edge references, in place, and returns the materialised survivors.
     */
    public static List<EntityNode> pruneUnreferencedMaterializedNodes(List<EntityNode> nodes, Set<String> initialUuids,
            Set<String> referencedUuids) {
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(initialUuids, "initialUuids");
        Objects.requireNonNull(referencedUuids, "referencedUuids");
        nodes.removeIf(n -> !initialUuids.contains(n.getUuid()) && !referencedUuids.contains(n.getUuid()));
        List<EntityNode> survivors = new ArrayList<>();
        for (EntityNode n : nodes) {
            if (!initialUuids.contains(n.getUuid())) {
                survivors.add(n);
            }
        }
        return survivors;
    }
}
