// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_node_operations.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static com.tekthar.graphiti.maintenance.TestHarness.entity;
import static com.tekthar.graphiti.maintenance.TestHarness.named;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.maintenance.DedupHelpers.DedupCandidateIndexes;
import com.tekthar.graphiti.maintenance.DedupHelpers.DedupResolutionState;
import com.tekthar.graphiti.maintenance.DedupHelpers.LshBand;
import com.tekthar.graphiti.models.EntityNode;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class DedupHelpersTest {
    private static long big(byte[] bytes) {
        long v = 0;
        for (byte b : bytes) {
            v = (v << 8) | (b & 0xFFL);
        }
        return v;
    }

    private static String repeat(char c, int n) {
        return String.valueOf(c).repeat(n);
    }

    @Test
    void blake2bMatchesPythonHashlib() {
        // Values from Python: int.from_bytes(blake2b(s.encode(), digest_size=8).digest(), 'big').
        assertEquals("7705568351334315143", Long.toUnsignedString(big(Blake2b.hash(utf8("0:abc"), 8))));
        assertEquals("8869559195517739721", Long.toUnsignedString(big(Blake2b.hash(utf8("31:lic"), 8))));
        assertEquals("16476032584258269876", Long.toUnsignedString(big(Blake2b.hash(new byte[0], 8))));
        assertEquals("10384424932072301570", Long.toUnsignedString(big(Blake2b.hash(utf8(repeat('x', 128)), 8))));
        assertEquals("8962578962434949606", Long.toUnsignedString(big(Blake2b.hash(utf8(repeat('y', 129)), 8))));
        assertEquals("7651359336849078874", Long.toUnsignedString(big(Blake2b.hash(utf8("5:é"), 8))));
        StringBuilder hex = new StringBuilder();
        for (byte b : Blake2b.hash(utf8("abc"), 64)) {
            hex.append(String.format("%02x", b & 0xFF));
        }
        assertEquals("ba80a53f981c4d0d6a2797b69f12f6e94c212f14685ac4b74b12bb6fdbffa2d17d87c5392aab792dc252d5de4533cc95"
                + "18d38aa8dbf1925ab92386edd4009923", hex.toString());
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void hashShingleAndMinhashMatchUpstreamValues() {
        assertEquals("7705568351334315143", Long.toUnsignedString(DedupHelpers.hashShingle("abc", 0)));
        List<Long> signature = DedupHelpers.minHashSignature(DedupHelpers.shingles("alice"));
        String[] expected = {"6442218702044509519", "5485487455325798234", "5209621350033769776",
            "848456258298321966", "1981166575756687985"};
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], Long.toUnsignedString(signature.get(i)));
        }
    }

    @Test
    void normalizeHelpers() {
        assertEquals("alice smith", DedupHelpers.normalizeStringExact("  Alice   Smith "));
        assertEquals("alice smith", DedupHelpers.normalizeNameForFuzzy("Alice-Smith!"));
    }

    @Test
    void nameEntropyVariants() {
        assertTrue(DedupHelpers.nameEntropy("alice") > DedupHelpers.nameEntropy("aaaaa"));
        assertEquals(0.0, DedupHelpers.nameEntropy(""));
    }

    @Test
    void hasHighEntropyRules() {
        assertTrue(DedupHelpers.hasHighEntropy("meaningful name"));
        assertFalse(DedupHelpers.hasHighEntropy("aa"));
    }

    @Test
    void shinglesAndCache() {
        Set<String> shingles = DedupHelpers.shingles("alice");
        assertEquals(new HashSet<>(Arrays.asList("ali", "lic", "ice")), shingles);
        assertEquals(shingles, DedupHelpers.cachedShingles("alice"));
        assertSame(DedupHelpers.cachedShingles("alice"), DedupHelpers.cachedShingles("alice"));
        assertEquals(Collections.singleton("a"), DedupHelpers.shingles("a"));
        assertTrue(DedupHelpers.shingles("ab").isEmpty());
        assertTrue(DedupHelpers.shingles("").isEmpty());
    }

    @Test
    void hashMinhashAndLsh() {
        List<String> shingles = Arrays.asList("abc", "bcd", "cde");
        List<Long> signature = DedupHelpers.minHashSignature(shingles);
        assertEquals(32, signature.size());
        List<LshBand> bands = DedupHelpers.lshBands(signature);
        assertEquals(8, bands.size());
        for (LshBand band : bands) {
            assertEquals(4, band.getValues().size());
        }
        Set<Long> hashes = new HashSet<>();
        for (String s : shingles) {
            hashes.add(DedupHelpers.hashShingle(s, 0));
        }
        assertEquals(3, hashes.size());
        assertTrue(DedupHelpers.minHashSignature(Collections.emptyList()).isEmpty());
    }

    @Test
    void jaccardSimilarityEdges() {
        Set<String> a = new HashSet<>(Arrays.asList("a", "b"));
        Set<String> b = new HashSet<>(Arrays.asList("a", "c"));
        assertEquals(1.0 / 3, DedupHelpers.jaccardSimilarity(a, b), 1e-10);
        assertEquals(1.0, DedupHelpers.jaccardSimilarity(new HashSet<>(), new HashSet<>()));
        assertEquals(0.0, DedupHelpers.jaccardSimilarity(a, new HashSet<>()));
    }

    @Test
    void buildCandidateIndexesPopulatesStructures() {
        EntityNode candidate = named("Bob Dylan");
        DedupCandidateIndexes indexes = DedupHelpers.buildCandidateIndexes(Collections.singletonList(candidate));

        assertSame(candidate, indexes.getNormalizedExisting().get("bob dylan").get(0));
        assertSame(candidate, indexes.getNodesByUuid().get(candidate.getUuid()));
        assertTrue(indexes.getShinglesByCandidate().containsKey(candidate.getUuid()));
        assertTrue(indexes.getLshBuckets().values().stream().anyMatch(b -> b.contains(candidate.getUuid())));
    }

    @Test
    void resolveWithSimilarityExactMatchUpdatesState() {
        EntityNode candidate = named("Charlie Parker");
        EntityNode extracted = named("Charlie Parker");
        DedupResolutionState state = new DedupResolutionState(1);

        DedupHelpers.resolveWithSimilarity(Collections.singletonList(extracted),
                DedupHelpers.buildCandidateIndexes(Collections.singletonList(candidate)), state);

        assertEquals(candidate.getUuid(), state.getResolvedNodes().get(0).getUuid());
        assertEquals(candidate.getUuid(), state.getUuidMap().get(extracted.getUuid()));
        assertTrue(state.getUnresolvedIndices().isEmpty());
        assertEquals(Collections.singletonList(new NodePair(extracted, candidate)), state.getDuplicatePairs());
    }

    @Test
    void resolveWithSimilarityShortNameExactMatchResolvesDeterministically() {
        EntityNode candidate = entity("Nate").labels("Entity", "Person").build();
        EntityNode extracted = entity("Nate").labels("Entity", "Person").build();
        DedupResolutionState state = new DedupResolutionState(1);

        DedupHelpers.resolveWithSimilarity(Collections.singletonList(extracted),
                DedupHelpers.buildCandidateIndexes(Collections.singletonList(candidate)), state);

        assertEquals(candidate.getUuid(), state.getResolvedNodes().get(0).getUuid());
        assertTrue(state.getUnresolvedIndices().isEmpty());
        assertEquals(Collections.singletonList(new NodePair(extracted, candidate)), state.getDuplicatePairs());
    }

    @Test
    void resolveWithSimilarityShortNameNoCandidateDefersToLlm() {
        EntityNode extracted = entity("Nate").labels("Entity", "Person").build();
        DedupResolutionState state = new DedupResolutionState(1);

        DedupHelpers.resolveWithSimilarity(Collections.singletonList(extracted),
                DedupHelpers.buildCandidateIndexes(Collections.emptyList()), state);

        assertNull(state.getResolvedNodes().get(0));
        assertTrue(state.getUuidMap().isEmpty());
        assertEquals(Collections.singletonList(0), state.getUnresolvedIndices());
        assertTrue(state.getDuplicatePairs().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Java", "Johnny Appleseed"})
    void resolveWithSimilarityMultipleExactMatchesDefersToLlm(String name) {
        DedupCandidateIndexes indexes = DedupHelpers.buildCandidateIndexes(Arrays.asList(named(name), named(name)));
        DedupResolutionState state = new DedupResolutionState(1);

        DedupHelpers.resolveWithSimilarity(Collections.singletonList(named(name)), indexes, state);

        assertNull(state.getResolvedNodes().get(0));
        assertEquals(Collections.singletonList(0), state.getUnresolvedIndices());
        assertTrue(state.getDuplicatePairs().isEmpty());
    }

    @Test
    void resolveWithSimilarityLowEntropyDefersResolution() {
        DedupResolutionState state = new DedupResolutionState(1);
        DedupHelpers.resolveWithSimilarity(Collections.singletonList(named("Bob")),
                DedupHelpers.buildCandidateIndexes(Collections.emptyList()), state);

        assertNull(state.getResolvedNodes().get(0));
        assertEquals(Collections.singletonList(0), state.getUnresolvedIndices());
    }

    @Test
    void resolveWithSimilarityFuzzyMatch() {
        EntityNode candidate = named("Joe-Michaels");
        EntityNode extracted = named("Joe Michaels");
        DedupResolutionState state = new DedupResolutionState(1);

        DedupHelpers.resolveWithSimilarity(Collections.singletonList(extracted),
                DedupHelpers.buildCandidateIndexes(Collections.singletonList(candidate)), state);

        assertEquals(candidate.getUuid(), state.getResolvedNodes().get(0).getUuid());
    }

    @Test
    void identityTypeForNodeUsesLabelWithIdentityProperties() {
        EntityNode node = entity("Acme").labels("Entity", "Party", "Company").build();
        Map<String, List<String>> both = new LinkedHashMap<>();
        both.put("Party", Collections.singletonList("party_id"));
        both.put("Company", Collections.singletonList("company_id"));

        assertEquals("Company", DedupHelpers.identityTypeForNode(node, both));
        assertEquals("Party", DedupHelpers.identityTypeForNode(node,
                Collections.singletonMap("Party", Collections.singletonList("party_id"))));
    }

    @Test
    void identityKeysCompareAsPythonValues() {
        Map<String, List<String>> props = Collections.singletonMap("Company", Collections.singletonList("code"));
        EntityNode a = entity("A").labels("Entity", "Company").attr("code", 1L).build();
        EntityNode b = entity("B").labels("Entity", "Company").attr("code", 1.0).build();
        EntityNode c = entity("C").labels("Entity", "Company").attr("code", "  1 ").build();
        EntityNode blank = entity("D").labels("Entity", "Company").attr("code", "  ").build();

        assertEquals(DedupHelpers.identityKeyForNode(a, props), DedupHelpers.identityKeyForNode(b, props));
        assertEquals(DedupHelpers.identityKeyForNode(a, props).hashCode(),
                DedupHelpers.identityKeyForNode(b, props).hashCode());
        assertNotEquals(DedupHelpers.identityKeyForNode(a, props), DedupHelpers.identityKeyForNode(c, props));
        assertNull(DedupHelpers.identityKeyForNode(blank, props));
    }

    @Test
    void promoteResolvedNodeMergesNonEmptyAttributesAndPromotesLabels() {
        EntityNode resolved = entity("Audrey").attr("age", 30L).attr("city", "Paris").build();
        EntityNode extracted = entity("Audrey").labels("Entity", "Person").attr("age", null).attr("city", " ")
                .attr("job", "chef").build();

        EntityNode result = DedupHelpers.promoteResolvedNode(extracted, resolved);

        assertSame(resolved, result);
        assertEquals(Arrays.asList("Entity", "Person"), result.getLabels());
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("age", 30L);
        expected.put("city", "Paris");
        expected.put("job", "chef");
        assertEquals(expected, result.getAttributes());
    }

    @Test
    void promoteResolvedNodeKeepsLabelsUnlessStrictSuperset() {
        EntityNode resolved = entity("Acme").labels("Entity", "Company").build();
        DedupHelpers.promoteResolvedNode(entity("Acme").labels("Entity", "Person").build(), resolved);
        assertEquals(Arrays.asList("Entity", "Company"), resolved.getLabels());
    }
}
