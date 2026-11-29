// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Differential/EdgeOperationsDifferentialTests.cs and
// TemporalEdgeUtilsDifferentialTests.cs.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.maintenance.DifferentialFixture.Case;
import com.tekthar.graphiti.maintenance.DifferentialFixture.Mismatches;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;

/** edge_operations.py and temporal_edge_utils.py against upstream's recorded results. */
class EdgeOperationsDifferentialTest {
    private static final String FILE = "edge_operations";
    private static final String TEMPORAL_FILE = "temporal_edge_utils";

    @Test
    void resolveEdgeContradictionsMatchesUpstream() {
        temporal("resolve_edge_contradictions", EdgeOperations::resolveEdgeContradictions);
    }

    @Test
    void applyTemporalInvalidationMatchesUpstream() {
        temporal("apply_temporal_invalidation", EdgeOperations::applyTemporalInvalidation);
    }

    @Test
    void enforceEdgeTypeSignaturesMatchesUpstream() {
        Mismatches m = new Mismatches("enforce_edge_type_signatures");
        for (Case c : DifferentialFixture.cases(FILE, "enforce_edge_type_signatures")) {
            List<EntityEdge> edges = new ArrayList<>();
            for (JsonNode e : c.input.get("edges")) {
                EntityEdge edge = edge(e.get("uuid").textValue());
                edge.setName(e.get("name").textValue());
                edge.setSourceNodeUuid(e.get("source").textValue());
                edge.setTargetNodeUuid(e.get("target").textValue());
                edge.getAttributes().putAll(DifferentialFixture.map(e.get("attributes")));
                edges.add(edge);
            }
            List<Map<String, Class<?>>> matching = new ArrayList<>();
            for (JsonNode names : c.input.get("matching")) {
                matching.add(typeMap(DifferentialFixture.strings(names)));
            }
            EdgeOperations.SignedEdges kept = EdgeOperations.enforceEdgeTypeSignatures(edges, matching,
                    edgeTypeMap(c.input.get("edge_type_map")), c.input.get("strict").booleanValue());

            List<Map<String, Object>> keptState = new ArrayList<>();
            for (EntityEdge e : kept.getEdges()) {
                Map<String, Object> state = new LinkedHashMap<>();
                state.put("uuid", e.getUuid());
                state.put("name", e.getName());
                state.put("attributes", e.getAttributes());
                keptState.add(state);
            }
            m.equal(c, c.output.get("kept"), keptState, "kept");
            List<List<String>> keptTypes = new ArrayList<>();
            for (Map<String, Class<?>> t : kept.getEdgeTypes()) {
                keptTypes.add(new ArrayList<>(t.keySet()));
            }
            m.equal(c, c.output.get("kept_types"), keptTypes, "kept_types");
        }
        m.assertNone();
    }

    @Test
    void edgeTypesForEndpointsMatchesUpstream() {
        Mismatches m = new Mismatches("_edge_types_for_endpoints");
        for (Case c : DifferentialFixture.cases(FILE, "edge_types_for_endpoints")) {
            Map<String, EntityNode> nodes = new HashMap<>();
            for (JsonNode n : c.input.get("nodes")) {
                EntityNode node = new EntityNode(n.get("uuid").textValue(), "g");
                node.setUuid(n.get("uuid").textValue());
                node.setLabels(DifferentialFixture.strings(n.get("labels")));
                nodes.put(node.getUuid(), node);
            }
            EntityEdge edge = edge("e");
            edge.setSourceNodeUuid(c.input.get("edge").get("source").textValue());
            edge.setTargetNodeUuid(c.input.get("edge").get("target").textValue());

            Map<String, Class<?>> result = EdgeOperations.edgeTypesForEndpoints(edge, nodes,
                    typeMap(DifferentialFixture.strings(c.input.get("edge_types"))),
                    edgeTypeMap(c.input.get("edge_type_map")));
            m.equal(c, c.output, new ArrayList<>(result.keySet()));
        }
        m.assertNone();
    }

    @Test
    void normalizeFutureTemporalBoundsMatchesUpstream() {
        Mismatches m = new Mismatches("normalize_future_temporal_bounds");
        for (Case c : DifferentialFixture.cases(TEMPORAL_FILE, "normalize_future_temporal_bounds")) {
            TemporalEdgeUtils.TemporalBounds bounds = TemporalEdgeUtils.normalizeFutureTemporalBounds(
                    c.input.get("fact").textValue(), DifferentialFixture.dateTime(c.input.get("reference_time")),
                    DifferentialFixture.dateTime(c.input.get("valid_at")),
                    DifferentialFixture.dateTime(c.input.get("invalid_at")));
            m.equal(c, c.output, Arrays.asList(bounds.getValidAt(), bounds.getInvalidAt()));
        }
        m.assertNone();
    }

    @Test
    void fromIsoFormatMatchesPython() {
        // ensure_utc(datetime.fromisoformat(text.replace('Z', '+00:00'))), the parse upstream applies to LLM
        // timestamps. Where Python raises OverflowError (the UTC conversion leaves the datetime range), the port
        // deliberately treats the text as unparseable, as for ValueError.
        Mismatches m = new Mismatches("fromisoformat");
        for (Case c : DifferentialFixture.cases(TEMPORAL_FILE, "fromisoformat")) {
            OffsetDateTime value = TemporalEdgeUtils.tryParseIsoDateTime(c.input.textValue());
            String error = DifferentialFixture.raises(c.output);
            if (error != null) {
                m.check(c, value == null, () -> "Python raised " + error + "; the port parsed " + value);
                continue;
            }
            m.check(c, value != null, () -> "Python parsed it; the port did not");
            if (value != null) {
                m.equal(c, c.output, value);
            }
        }
        m.assertNone();
    }

    /**
     * Cases marked {@code deviation} are where upstream raises OverflowError; their recorded output is upstream's
     * result with the out-of-range timestamp left out, which is what the port does.
     */
    @Test
    void applyExtractedTimestampsMatchesUpstream() {
        Mismatches m = new Mismatches("apply_extracted_timestamps");
        for (Case c : DifferentialFixture.cases(TEMPORAL_FILE, "apply_extracted_timestamps")) {
            EntityEdge edge = edge("e");
            edge.setFact(c.input.get("fact").textValue());
            edge.setValidAt(DifferentialFixture.dateTime(c.input.get("edge_valid_at")));
            edge.setInvalidAt(DifferentialFixture.dateTime(c.input.get("edge_invalid_at")));
            String validAt = c.input.get("valid_at").isNull() ? null : c.input.get("valid_at").textValue();
            String invalidAt = c.input.get("invalid_at").isNull() ? null : c.input.get("invalid_at").textValue();

            TemporalEdgeUtils.applyExtractedTimestamps(edge, validAt, invalidAt,
                    DifferentialFixture.dateTime(c.input.get("reference_time")));
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("valid_at", edge.getValidAt());
            state.put("invalid_at", edge.getInvalidAt());
            m.equal(c, c.output, state);
        }
        m.assertNone();
    }

    private static void temporal(String function,
            BiFunction<EntityEdge, List<EntityEdge>, List<EntityEdge>> port) {
        Mismatches m = new Mismatches(function);
        for (Case c : DifferentialFixture.cases(FILE, function)) {
            EntityEdge resolved = edge(c.input.get("resolved"));
            List<EntityEdge> candidates = new ArrayList<>();
            for (JsonNode e : c.input.get("candidates")) {
                candidates.add(edge(e));
            }
            List<EntityEdge> invalidated = port.apply(resolved, candidates);

            List<String> uuids = new ArrayList<>();
            for (EntityEdge e : invalidated) {
                uuids.add(e.getUuid());
            }
            m.equal(c, c.output.get("invalidated"), uuids, "invalidated");
            m.equal(c, c.output.get("resolved"), state(resolved), "resolved edge");
            List<Map<String, Object>> states = new ArrayList<>();
            for (EntityEdge e : candidates) {
                states.add(state(e));
            }
            m.equal(c, c.output.get("candidates"), states, "candidates");
        }
        m.assertNone();
    }

    private static Map<String, Object> state(EntityEdge e) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("uuid", e.getUuid());
        state.put("valid_at", e.getValidAt());
        state.put("invalid_at", e.getInvalidAt());
        state.put("expired_at", e.getExpiredAt());
        return state;
    }

    private static EntityEdge edge(JsonNode state) {
        EntityEdge edge = edge(state.get("uuid").textValue());
        edge.setValidAt(DifferentialFixture.dateTime(state.get("valid_at")));
        edge.setInvalidAt(DifferentialFixture.dateTime(state.get("invalid_at")));
        edge.setExpiredAt(DifferentialFixture.dateTime(state.get("expired_at")));
        return edge;
    }

    static EntityEdge edge(String uuid) {
        EntityEdge edge = new EntityEdge("g", "s", "t", OffsetDateTime.of(2024, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC),
                "RELATES_TO", "fact " + uuid);
        edge.setUuid(uuid);
        return edge;
    }

    private static Map<String, Class<?>> typeMap(List<String> names) {
        Map<String, Class<?>> map = new LinkedHashMap<>();
        for (String n : names) {
            map.put(n, Object.class);
        }
        return map;
    }

    private static Map<EdgeTypeSignature, List<String>> edgeTypeMap(JsonNode map) {
        Map<EdgeTypeSignature, List<String>> result = new LinkedHashMap<>();
        for (JsonNode e : map) {
            result.put(EdgeTypeSignature.of(e.get(0).textValue(), e.get(1).textValue()),
                    DifferentialFixture.strings(e.get(2)));
        }
        return result;
    }
}
