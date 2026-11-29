// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Differential/DedupHelpersDifferentialTests.cs.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.maintenance.DedupHelpers.DedupResolutionState;
import com.tekthar.graphiti.maintenance.DifferentialFixture.Case;
import com.tekthar.graphiti.maintenance.DifferentialFixture.Mismatches;
import com.tekthar.graphiti.models.EntityNode;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** dedup_helpers.py against upstream's recorded results. */
class DedupHelpersDifferentialTest {
    private static final String FILE = "dedup_helpers";

    @Test
    void normalizeStringExactMatchesUpstream() {
        stringFunction("normalize_string_exact", DedupHelpers::normalizeStringExact);
    }

    @Test
    void normalizeNameForFuzzyMatchesUpstream() {
        stringFunction("normalize_name_for_fuzzy", DedupHelpers::normalizeNameForFuzzy);
    }

    @Test
    void nameEntropyMatchesUpstream() {
        // Java's log and C's log2 may differ in the last bit.
        Mismatches m = new Mismatches("_name_entropy");
        for (Case c : DifferentialFixture.cases(FILE, "name_entropy")) {
            m.equal(c, c.output, DedupHelpers.nameEntropy(c.input.textValue()), "output", 1e-12);
        }
        m.assertNone();
    }

    @Test
    void hasHighEntropyMatchesUpstream() {
        Mismatches m = new Mismatches("_has_high_entropy");
        for (Case c : DifferentialFixture.cases(FILE, "has_high_entropy")) {
            m.equal(c, c.output, DedupHelpers.hasHighEntropy(c.input.textValue()));
        }
        m.assertNone();
    }

    @Test
    void shinglesMatchesUpstream() {
        Mismatches m = new Mismatches("_shingles");
        for (Case c : DifferentialFixture.cases(FILE, "shingles")) {
            m.equal(c, c.output, DedupHelpers.shingles(c.input.textValue()));
        }
        m.assertNone();
    }

    private static List<BigInteger> unsigned(List<Long> values) {
        List<BigInteger> result = new ArrayList<>();
        for (long v : values) {
            result.add(new BigInteger(Long.toUnsignedString(v)));
        }
        return result;
    }

    @Test
    void minHashSignatureMatchesUpstream() {
        Mismatches m = new Mismatches("_minhash_signature");
        for (Case c : DifferentialFixture.cases(FILE, "minhash_signature")) {
            List<Long> signature = DedupHelpers.minHashSignature(DifferentialFixture.strings(c.input));
            m.equal(c, c.output, unsigned(signature));
        }
        m.assertNone();
    }

    @Test
    void lshBandsMatchesUpstream() {
        Mismatches m = new Mismatches("_lsh_bands");
        for (Case c : DifferentialFixture.cases(FILE, "lsh_bands")) {
            List<Long> signature = new ArrayList<>();
            for (JsonNode e : c.input) {
                signature.add(e.bigIntegerValue().longValue());
            }
            List<List<BigInteger>> bands = new ArrayList<>();
            for (DedupHelpers.LshBand band : DedupHelpers.lshBands(signature)) {
                bands.add(unsigned(band.getValues()));
            }
            m.equal(c, c.output, bands);
        }
        m.assertNone();
    }

    @Test
    void jaccardSimilarityMatchesUpstream() {
        Mismatches m = new Mismatches("_jaccard_similarity");
        for (Case c : DifferentialFixture.cases(FILE, "jaccard_similarity")) {
            Set<String> a = new HashSet<>(DifferentialFixture.strings(c.input.get(0)));
            Set<String> b = new HashSet<>(DifferentialFixture.strings(c.input.get(1)));
            m.equal(c, c.output, DedupHelpers.jaccardSimilarity(a, b));
        }
        m.assertNone();
    }

    @Test
    void resolveWithSimilarityMatchesUpstream() {
        Mismatches m = new Mismatches("_resolve_with_similarity");
        for (Case c : DifferentialFixture.cases(FILE, "resolve_with_similarity")) {
            List<EntityNode> existing = new ArrayList<>();
            for (JsonNode e : c.input.get("existing")) {
                existing.add(node(e));
            }
            List<EntityNode> extracted = new ArrayList<>();
            for (JsonNode e : c.input.get("extracted")) {
                extracted.add(node(e));
            }
            DedupHelpers.DedupCandidateIndexes indexes = DedupHelpers.buildCandidateIndexes(existing);
            DedupResolutionState state = new DedupResolutionState(extracted.size());
            DedupHelpers.resolveWithSimilarity(extracted, indexes, state);

            JsonNode orderDependent = c.output.get("order_dependent");
            List<String> resolved = new ArrayList<>();
            for (EntityNode n : state.getResolvedNodes()) {
                resolved.add(n == null ? null : n.getUuid());
            }
            if (orderDependent.size() > 0) {
                // Upstream picks among equally good fuzzy candidates in Python set order, which changes from run to
                // run; any of them is correct. Check those picks against the allowed set, the rest exactly.
                JsonNode expected = c.output.get("resolved");
                for (int i = 0; i < resolved.size(); i++) {
                    JsonNode allowed = orderDependent.get(Integer.toString(i));
                    if (allowed != null) {
                        String r = resolved.get(i);
                        int index = i;
                        m.check(c, r != null && DifferentialFixture.strings(allowed).contains(r),
                                () -> "resolved[" + index + "] = " + r + " is not one of " + allowed);
                    } else {
                        m.equal(c, expected.get(i), resolved.get(i), "resolved[" + i + "]");
                    }
                }
                m.equal(c, c.output.get("unresolved_indices"), state.getUnresolvedIndices(), "unresolved_indices");
                continue;
            }

            m.equal(c, c.output.get("resolved"), resolved, "resolved");
            m.equal(c, c.output.get("unresolved_indices"), state.getUnresolvedIndices(), "unresolved_indices");
            m.equal(c, c.output.get("uuid_map"), state.getUuidMap(), "uuid_map");
            List<List<String>> pairs = new ArrayList<>();
            for (NodePair p : state.getDuplicatePairs()) {
                pairs.add(Arrays.asList(p.getExtracted().getUuid(), p.getResolved().getUuid()));
            }
            m.equal(c, c.output.get("duplicate_pairs"), pairs, "duplicate_pairs");
            List<Map<String, Object>> after = new ArrayList<>();
            for (EntityNode n : existing) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("uuid", n.getUuid());
                entry.put("labels", n.getLabels());
                entry.put("attributes", n.getAttributes());
                after.add(entry);
            }
            m.equal(c, c.output.get("existing_after"), after, "existing nodes after resolution");
        }
        m.assertNone();
    }

    private static void stringFunction(String name, Function<String, String> port) {
        Mismatches m = new Mismatches(name);
        for (Case c : DifferentialFixture.cases(FILE, name)) {
            m.equal(c, c.output, port.apply(c.input.textValue()));
        }
        m.assertNone();
    }

    private static EntityNode node(JsonNode e) {
        EntityNode node = new EntityNode(e.get("name").textValue(), "g");
        node.setUuid(e.get("uuid").textValue());
        node.setLabels(DifferentialFixture.strings(e.get("labels")));
        node.setAttributes(DifferentialFixture.map(e.get("attributes")));
        node.setCreatedAt(OffsetDateTime.of(2024, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
        return node;
    }
}
