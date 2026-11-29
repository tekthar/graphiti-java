// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Differential/AttributeAndPromptDifferentialTests.cs,
// TextAndBulkUtilsDifferentialTests.cs and ChunkingAndCommunityDifferentialTests.cs (the maintenance functions).

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.driver.Neighbor;
import com.tekthar.graphiti.maintenance.DifferentialFixture.Case;
import com.tekthar.graphiti.maintenance.DifferentialFixture.Mismatches;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.prompts.Nullable;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** attribute_utils.py, bulk_utils.py and community_operations.py against upstream's recorded results. */
class AttributeBulkCommunityDifferentialTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    // The generator's Pydantic models, field for field:
    //
    //     class DiffPerson(BaseModel):
    //         full_name: str
    //         phones: str | None = Field(default=None, max_length=20)
    //         aliases: list[str] | None = None
    //         industry: str | None = None
    //         notes: str | None = Field(default=None, max_length=0)
    //         tags: list[str]
    //         bio: str = Field(default='', max_length=5)
    //
    //     class DiffEmpty(BaseModel):
    //         pass
    static final class DiffPerson {
        @JsonProperty(required = true)
        String fullName;

        @MaxLength(20)
        @Nullable
        String phones;

        @Nullable
        List<String> aliases;

        @Nullable
        String industry;

        @MaxLength(0)
        @Nullable
        String notes;

        @JsonProperty(required = true)
        List<String> tags;

        @MaxLength(5)
        String bio = "";
    }

    static final class DiffEmpty {
    }

    private static Class<?> model(JsonNode input) {
        switch (input.get("model").textValue()) {
            case "DiffPerson":
                return DiffPerson.class;
            case "DiffEmpty":
                return DiffEmpty.class;
            default:
                throw new UnsupportedOperationException(input.get("model").textValue());
        }
    }

    @Test
    void capStringAttributesMatchesUpstream() {
        Mismatches m = new Mismatches("cap_string_attributes");
        for (Case c : DifferentialFixture.cases("attribute_utils", "cap_string_attributes")) {
            AttributeUtils.CappedAttributes result = AttributeUtils.capStringAttributes(
                    DifferentialFixture.map(c.input.get("response")), model(c.input),
                    c.input.get("default_max_length").intValue(), "", "", "", null);
            m.equal(c, c.output.get("kept"), result.getAttributes(), "kept");
            m.equal(c, c.output.get("dropped"), result.getDropped(), "dropped");
        }
        m.assertNone();
    }

    @Test
    void applyCappedAttributesMatchesUpstream() {
        Mismatches m = new Mismatches("apply_capped_attributes");
        for (Case c : DifferentialFixture.cases("attribute_utils", "apply_capped_attributes")) {
            AttributeUtils.MergeMode mode = "overlay".equals(c.input.get("merge_mode").textValue())
                    ? AttributeUtils.MergeMode.OVERLAY : AttributeUtils.MergeMode.REPLACE;
            AttributeUtils.CappedAttributes result = AttributeUtils.applyCappedAttributes(
                    DifferentialFixture.map(c.input.get("response")), model(c.input),
                    DifferentialFixture.map(c.input.get("prior")), mode, c.input.get("default_max_length").intValue(),
                    "", "", "", null);

            m.equal(c, c.output.get("dropped"), result.getDropped(), "dropped");

            // Replace mode restores dropped fields in Python set order, which is arbitrary; compare those keys as a set
            // and every other key in order.
            JsonNode expected = c.output.get("merged");
            Set<String> dropped = result.getDropped();
            Map<String, Object> rest = new LinkedHashMap<>();
            Map<String, Object> restored = new TreeMap<>();
            for (Map.Entry<String, Object> e : result.getAttributes().entrySet()) {
                (dropped.contains(e.getKey()) ? restored : rest).put(e.getKey(), e.getValue());
            }
            m.equal(c, filter(expected, k -> !dropped.contains(k), false), rest, "merged");
            m.equal(c, filter(expected, dropped::contains, true), restored, "restored fields");
        }
        m.assertNone();
    }

    /** The entries of a recorded dict whose keys pass {@code keep}: in order, or sorted by key. */
    private static JsonNode filter(JsonNode map, Function<String, Boolean> keep, boolean sort) {
        Map<String, JsonNode> kept = sort ? new TreeMap<>() : new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = map.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> f = fields.next();
            if (keep.apply(f.getKey())) {
                kept.put(f.getKey(), f.getValue());
            }
        }
        ObjectNode result = MAPPER.createObjectNode();
        kept.forEach(result::set);
        return result;
    }

    // bulk_utils

    private static List<Map.Entry<String, String>> pairs(JsonNode list) {
        List<Map.Entry<String, String>> result = new ArrayList<>();
        for (JsonNode p : list) {
            result.add(new AbstractMap.SimpleImmutableEntry<>(p.get(0).textValue(), p.get(1).textValue()));
        }
        return result;
    }

    private static List<List<String>> sorted(Map<String, String> map) {
        List<List<String>> result = new ArrayList<>();
        new TreeMap<>(map).forEach((k, v) -> result.add(Arrays.asList(k, v)));
        return result;
    }

    private static JsonNode sorted(JsonNode map) {
        TreeMap<String, String> tree = new TreeMap<>();
        map.fields().forEachRemaining(f -> tree.put(f.getKey(), f.getValue().textValue()));
        ArrayNode result = MAPPER.createArrayNode();
        tree.forEach((k, v) -> result.add(MAPPER.createArrayNode().add(k).add(v)));
        return result;
    }

    @Test
    void compressUuidMapMatchesUpstream() {
        Mismatches m = new Mismatches("compress_uuid_map");
        for (Case c : DifferentialFixture.cases("bulk_utils", "compress_uuid_map")) {
            // Upstream builds the map from a set, so its key order is arbitrary: compare as a map.
            m.equal(c, sorted(c.output), sorted(BulkUtils.compressUuidMap(pairs(c.input))), "map");
        }
        m.assertNone();
    }

    @Test
    void buildDirectedUuidMapMatchesUpstream() {
        Mismatches m = new Mismatches("_build_directed_uuid_map");
        for (Case c : DifferentialFixture.cases("bulk_utils", "build_directed_uuid_map")) {
            m.equal(c, sorted(c.output), sorted(BulkUtils.buildDirectedUuidMap(pairs(c.input))), "map");
        }
        m.assertNone();
    }

    @Test
    void resolveEdgePointersMatchesUpstream() {
        Mismatches m = new Mismatches("resolve_edge_pointers");
        for (Case c : DifferentialFixture.cases("bulk_utils", "resolve_edge_pointers")) {
            List<EntityEdge> edges = new ArrayList<>();
            for (JsonNode e : c.input.get("edges")) {
                EntityEdge edge = EdgeOperationsDifferentialTest.edge(e.get(0).textValue());
                edge.setSourceNodeUuid(e.get(1).textValue());
                edge.setTargetNodeUuid(e.get(2).textValue());
                edges.add(edge);
            }
            Map<String, String> uuidMap = new LinkedHashMap<>();
            c.input.get("uuid_map").fields().forEachRemaining(f -> uuidMap.put(f.getKey(), f.getValue().textValue()));

            List<EntityEdge> kept = BulkUtils.resolveEdgePointers(edges, uuidMap);
            List<String> keptUuids = new ArrayList<>();
            for (EntityEdge e : kept) {
                keptUuids.add(e.getUuid());
            }
            m.equal(c, c.output.get("kept"), keptUuids, "kept");
            List<List<String>> state = new ArrayList<>();
            for (EntityEdge e : edges) {
                state.add(Arrays.asList(e.getUuid(), e.getSourceNodeUuid(), e.getTargetNodeUuid()));
            }
            m.equal(c, c.output.get("edges"), state, "edges");
        }
        m.assertNone();
    }

    // community_operations

    @Test
    void labelPropagationMatchesUpstream() {
        // The generator keeps only graphs on which upstream terminates; on graphs where it oscillates forever the
        // port stops (a documented deviation), which no fixture can record.
        Mismatches m = new Mismatches("label_propagation");
        for (Case c : DifferentialFixture.cases("community_operations", "label_propagation")) {
            Map<String, List<Neighbor>> projection = new LinkedHashMap<>();
            for (JsonNode entry : c.input) {
                List<Neighbor> neighbors = new ArrayList<>();
                for (JsonNode n : entry.get(1)) {
                    neighbors.add(new Neighbor(n.get(0).textValue(), n.get(1).intValue()));
                }
                projection.put(entry.get(0).textValue(), neighbors);
            }
            m.equal(c, c.output, CommunityOperations.labelPropagation(projection));
        }
        m.assertNone();
    }
}
