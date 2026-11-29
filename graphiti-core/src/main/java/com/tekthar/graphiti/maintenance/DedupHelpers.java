// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/dedup_helpers.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.prompts.PythonText;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Deterministic entity deduplication helpers: exact names, MinHash/LSH fuzzy names and identity properties.
 *
 * <p>Hashing is upstream's: 64-bit big-endian BLAKE2b of {@code "{seed}:{shingle}"} in UTF-8, so signatures and LSH
 * buckets equal upstream's for the same names. Hashes are unsigned 64-bit values held in a {@code long}; compare them
 * with {@link Long#compareUnsigned} and print them with {@link Long#toUnsignedString(long)}.
 */
public final class DedupHelpers {
    /** Upstream {@code ENTITY_BASE_LABEL}: the label every entity carries. */
    public static final String ENTITY_BASE_LABEL = "Entity";

    /** Upstream {@code _NAME_ENTROPY_THRESHOLD}: names below this entropy skip fuzzy matching. */
    public static final double NAME_ENTROPY_THRESHOLD = 1.5;

    /** Upstream {@code _MIN_NAME_LENGTH}. */
    public static final int MIN_NAME_LENGTH = 6;

    /** Upstream {@code _MIN_TOKEN_COUNT}. */
    public static final int MIN_TOKEN_COUNT = 2;

    /** Upstream {@code _FUZZY_JACCARD_THRESHOLD}: the shingle Jaccard similarity a fuzzy match needs. */
    public static final double FUZZY_JACCARD_THRESHOLD = 0.9;

    /** Upstream {@code _MINHASH_PERMUTATIONS}. */
    public static final int MINHASH_PERMUTATIONS = 32;

    /** Upstream {@code _MINHASH_BAND_SIZE}. */
    public static final int MINHASH_BAND_SIZE = 4;

    private static final int SHINGLE_CACHE_SIZE = 512;

    private static final Map<String, Set<String>> SHINGLE_CACHE = new ConcurrentHashMap<>();

    // Python's \s on str, which also matches U+001C to U+001F.
    private static final Pattern WHITESPACE = Pattern.compile("[" + PythonText.WHITESPACE_CLASS + "]+");

    private static final Pattern NON_FUZZY_CHARS = Pattern.compile("[^a-z0-9' ]");

    private static final double LN2 = Math.log(2.0);

    private DedupHelpers() {
    }

    /**
     * Lowercases and collapses whitespace so equal names map to the same key (upstream
     * {@code _normalize_string_exact}).
     */
    public static String normalizeStringExact(String name) {
        Objects.requireNonNull(name, "name");
        return PythonText.strip(WHITESPACE.matcher(PythonText.lower(name)).replaceAll(" "));
    }

    /**
     * A fuzzier form that keeps only {@code a-z}, digits, apostrophes and single spaces, for shingles (upstream
     * {@code _normalize_name_for_fuzzy}).
     */
    public static String normalizeNameForFuzzy(String name) {
        String normalized = replaceCodePoints(normalizeStringExact(name));
        normalized = PythonText.strip(normalized);
        return WHITESPACE.matcher(normalized).replaceAll(" ");
    }

    // re.sub(r"[^a-z0-9' ]", " ", s): one space per code point (a surrogate pair is one character in Python).
    private static String replaceCodePoints(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        text.codePoints().forEach(cp -> {
            if ((cp >= 'a' && cp <= 'z') || (cp >= '0' && cp <= '9') || cp == '\'' || cp == ' ') {
                sb.append((char) cp);
            } else {
                sb.append(' ');
            }
        });
        return sb.toString();
    }

    /**
     * Shannon entropy (bits) over the characters of a name, ignoring spaces (upstream {@code _name_entropy}). Short or
     * repetitive names score low.
     */
    public static double nameEntropy(String normalizedName) {
        Objects.requireNonNull(normalizedName, "normalizedName");
        if (normalizedName.isEmpty()) {
            return 0.0;
        }
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        normalizedName.replace(" ", "").codePoints().forEach(cp -> counts.merge(cp, 1, Integer::sum));
        int total = 0;
        for (int count : counts.values()) {
            total += count;
        }
        if (total == 0) {
            return 0.0;
        }
        double entropy = 0.0;
        for (int count : counts.values()) {
            double probability = (double) count / total;
            entropy -= probability * log2(probability);
        }
        return entropy;
    }

    private static double log2(double value) {
        // Exact for powers of two, as C's log2.
        if (value > 0 && (Double.doubleToRawLongBits(value) & 0x000FFFFFFFFFFFFFL) == 0) {
            return Math.getExponent(value);
        }
        return Math.log(value) / LN2;
    }

    /** Whether a name is long and varied enough for fuzzy matching (upstream {@code _has_high_entropy}). */
    public static boolean hasHighEntropy(String normalizedName) {
        Objects.requireNonNull(normalizedName, "normalizedName");
        int tokenCount = PythonText.split(normalizedName).size();
        if (PythonText.codePointLength(normalizedName) < MIN_NAME_LENGTH && tokenCount < MIN_TOKEN_COUNT) {
            return false;
        }
        return nameEntropy(normalizedName) >= NAME_ENTROPY_THRESHOLD;
    }

    /**
     * The 3-character shingles of a name with spaces removed (upstream {@code _shingles}). A name of one character is
     * its own shingle; an empty name has none.
     */
    public static Set<String> shingles(String normalizedName) {
        Objects.requireNonNull(normalizedName, "normalizedName");
        String cleaned = normalizedName.replace(" ", "");
        int[] codePoints = cleaned.codePoints().toArray();
        Set<String> result = new LinkedHashSet<>();
        if (codePoints.length < 2) {
            if (!cleaned.isEmpty()) {
                result.add(cleaned);
            }
            return result;
        }
        for (int i = 0; i < codePoints.length - 2; i++) {
            result.add(new String(codePoints, i, 3));
        }
        return result;
    }

    /**
     * {@link #shingles}, cached per name (upstream {@code _cached_shingles}, an {@code lru_cache} of 512). The cache is
     * cleared when full rather than evicting the least recently used entry; results are the same. The returned set is
     * unmodifiable.
     */
    public static Set<String> cachedShingles(String name) {
        Objects.requireNonNull(name, "name");
        Set<String> cached = SHINGLE_CACHE.get(name);
        if (cached != null) {
            return cached;
        }
        if (SHINGLE_CACHE.size() >= SHINGLE_CACHE_SIZE) {
            SHINGLE_CACHE.clear();
        }
        return SHINGLE_CACHE.computeIfAbsent(name, n -> Collections.unmodifiableSet(shingles(n)));
    }

    /**
     * The 64-bit hash of a shingle for one permutation seed: BLAKE2b with an 8-byte digest of
     * {@code "{seed}:{shingle}"}, read big-endian (upstream {@code _hash_shingle}). Unsigned, in a {@code long}.
     */
    public static long hashShingle(String shingle, int seed) {
        Objects.requireNonNull(shingle, "shingle");
        byte[] digest = Blake2b.hash((seed + ":" + shingle).getBytes(StandardCharsets.UTF_8), 8);
        long value = 0;
        for (byte b : digest) {
            value = (value << 8) | (b & 0xFFL);
        }
        return value;
    }

    /**
     * The MinHash signature of a shingle set over {@link #MINHASH_PERMUTATIONS} seeds, or empty for no shingles
     * (upstream {@code _minhash_signature}). Values are unsigned.
     */
    public static List<Long> minHashSignature(Iterable<String> shingles) {
        Objects.requireNonNull(shingles, "shingles");
        List<String> list = new ArrayList<>();
        for (String s : shingles) {
            list.add(s);
        }
        List<Long> signature = new ArrayList<>(MINHASH_PERMUTATIONS);
        if (list.isEmpty()) {
            return signature;
        }
        for (int seed = 0; seed < MINHASH_PERMUTATIONS; seed++) {
            long min = -1L; // the largest unsigned value
            for (String shingle : list) {
                long hash = hashShingle(shingle, seed);
                if (Long.compareUnsigned(hash, min) < 0) {
                    min = hash;
                }
            }
            signature.add(min);
        }
        return signature;
    }

    /**
     * Splits a signature into complete bands of {@link #MINHASH_BAND_SIZE} hashes (upstream {@code _lsh_bands}); a
     * trailing partial band is dropped.
     */
    public static List<LshBand> lshBands(List<Long> signature) {
        Objects.requireNonNull(signature, "signature");
        List<LshBand> bands = new ArrayList<>();
        for (int start = 0; start + MINHASH_BAND_SIZE <= signature.size(); start += MINHASH_BAND_SIZE) {
            bands.add(new LshBand(signature.get(start), signature.get(start + 1), signature.get(start + 2),
                    signature.get(start + 3)));
        }
        return bands;
    }

    /**
     * Jaccard similarity of two shingle sets; two empty sets score 1, one empty set 0 (upstream
     * {@code _jaccard_similarity}).
     */
    public static double jaccardSimilarity(Set<String> a, Set<String> b) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        if (a.isEmpty() && b.isEmpty()) {
            return 1.0;
        }
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        int intersection = 0;
        for (String s : a) {
            if (b.contains(s)) {
                intersection++;
            }
        }
        int union = a.size() + b.size() - intersection;
        return union > 0 ? (double) intersection / union : 0.0;
    }

    /**
     * Merges the extracted node's non-empty attributes into the canonical node and, when the extracted node's specific
     * labels strictly include the canonical node's, promotes the canonical node to them (upstream
     * {@code _promote_resolved_node}). Returns {@code resolvedNode}, changed in place.
     */
    public static EntityNode promoteResolvedNode(EntityNode extractedNode, EntityNode resolvedNode) {
        Objects.requireNonNull(extractedNode, "extractedNode");
        Objects.requireNonNull(resolvedNode, "resolvedNode");
        mergeNonEmptyAttributes(resolvedNode, extractedNode);

        List<String> resolvedSpecific = specificLabels(resolvedNode.getLabels());
        List<String> extractedSpecific = specificLabels(extractedNode.getLabels());
        Set<String> resolvedSet = new HashSet<>(resolvedSpecific);
        Set<String> extractedSet = new HashSet<>(extractedSpecific);
        boolean properSubset = extractedSet.containsAll(resolvedSet) && extractedSet.size() > resolvedSet.size();
        if (!properSubset) {
            return resolvedNode;
        }
        List<String> promoted = new ArrayList<>();
        promoted.add(ENTITY_BASE_LABEL);
        for (String label : resolvedSpecific) {
            if (!promoted.contains(label)) {
                promoted.add(label);
            }
        }
        for (String label : extractedSpecific) {
            if (!promoted.contains(label)) {
                promoted.add(label);
            }
        }
        resolvedNode.setLabels(promoted);
        return resolvedNode;
    }

    private static List<String> specificLabels(List<String> labels) {
        List<String> result = new ArrayList<>();
        for (String label : labels) {
            if (!ENTITY_BASE_LABEL.equals(label)) {
                result.add(label);
            }
        }
        return result;
    }

    /**
     * Overlays the extracted node's attributes on the canonical node, skipping null and blank-string values so they
     * never erase existing data (upstream {@code _merge_non_empty_attributes}).
     */
    public static void mergeNonEmptyAttributes(EntityNode resolvedNode, EntityNode extractedNode) {
        Objects.requireNonNull(resolvedNode, "resolvedNode");
        Objects.requireNonNull(extractedNode, "extractedNode");
        if (extractedNode.getAttributes().isEmpty()) {
            return;
        }
        for (Map.Entry<String, Object> entry : new ArrayList<>(extractedNode.getAttributes().entrySet())) {
            Object normalized = PythonText.normalize(entry.getValue());
            if (normalized == null
                    || (normalized instanceof String && PythonText.strip((String) normalized).isEmpty())) {
                continue;
            }
            resolvedNode.getAttributes().put(entry.getKey(), entry.getValue());
        }
    }

    /**
     * The node's most specific label (the last one, other than {@code Entity}) that has configured identity
     * properties, or {@code null} (upstream {@code _identity_type_for_node}).
     */
    public static String identityTypeForNode(EntityNode node, Map<String, List<String>> identityProperties) {
        Objects.requireNonNull(node, "node");
        if (identityProperties == null || identityProperties.isEmpty()) {
            return null;
        }
        List<String> labels = node.getLabels();
        for (int i = labels.size() - 1; i >= 0; i--) {
            String label = labels.get(i);
            if (!ENTITY_BASE_LABEL.equals(label) && identityProperties.containsKey(label)) {
                return label;
            }
        }
        return null;
    }

    /**
     * An identity value as upstream compares it: strings trimmed (empty is no value), booleans and numbers as they are
     * (NaN is no value), anything else no value (upstream {@code _normalize_identity_value}). Numbers come back as
     * {@link Long}, {@link BigInteger} or {@link Double}.
     */
    public static Object normalizeIdentityValue(Object value) {
        value = PythonText.normalize(value);
        if (value == null) {
            return null;
        }
        if (value instanceof String) {
            String trimmed = PythonText.strip((String) value);
            return trimmed.isEmpty() ? null : trimmed;
        }
        if (value instanceof Boolean || value instanceof Long || value instanceof BigInteger) {
            return value;
        }
        if (value instanceof Double) {
            return ((Double) value).isNaN() ? null : value;
        }
        return null;
    }

    /**
     * The node's identity: its identity type and the normalised values of that type's identity properties, or
     * {@code null} when it has no identity type or lacks any of the values (upstream {@code _identity_key_for_node}).
     */
    public static IdentityKey identityKeyForNode(EntityNode node, Map<String, List<String>> identityProperties) {
        String identityType = identityTypeForNode(node, identityProperties);
        if (identityType == null || identityProperties == null) {
            return null;
        }
        List<String> propertyNames = identityProperties.get(identityType);
        if (propertyNames == null || propertyNames.isEmpty()) {
            return null;
        }
        List<Map.Entry<String, Object>> values = new ArrayList<>();
        for (String propertyName : propertyNames) {
            Object value = normalizeIdentityValue(node.getAttributes().get(propertyName));
            if (value == null) {
                return null;
            }
            values.add(new java.util.AbstractMap.SimpleImmutableEntry<>(propertyName, value));
        }
        return new IdentityKey(identityType, values);
    }

    /**
     * Resolves nodes whose identity properties equal a candidate's, picking the oldest match (by
     * {@code createdAt}, then {@code uuid}) (upstream {@code _resolve_with_identity_properties}).
     */
    public static void resolveWithIdentityProperties(List<EntityNode> extractedNodes, DedupCandidateIndexes indexes,
            DedupResolutionState state, Map<String, List<String>> identityProperties) {
        Objects.requireNonNull(extractedNodes, "extractedNodes");
        Objects.requireNonNull(indexes, "indexes");
        Objects.requireNonNull(state, "state");
        if (identityProperties == null || identityProperties.isEmpty()) {
            return;
        }
        for (int idx = 0; idx < extractedNodes.size(); idx++) {
            EntityNode node = extractedNodes.get(idx);
            if (state.getResolvedNodes().get(idx) != null) {
                continue;
            }
            IdentityKey identityKey = identityKeyForNode(node, identityProperties);
            if (identityKey == null) {
                continue;
            }
            List<EntityNode> matches = new ArrayList<>();
            for (EntityNode candidate : indexes.getExistingNodes()) {
                if (!candidate.getUuid().equals(node.getUuid())
                        && identityKey.equals(identityKeyForNode(candidate, identityProperties))) {
                    matches.add(candidate);
                }
            }
            if (matches.isEmpty()) {
                continue;
            }
            matches.sort(Comparator.comparing(EntityNode::getCreatedAt)
                    .thenComparing(EntityNode::getUuid, PythonText.CODE_POINT_ORDER));
            EntityNode match = promoteResolvedNode(node, matches.get(0));
            state.getResolvedNodes().set(idx, match);
            state.getUuidMap().put(node.getUuid(), match.getUuid());
            state.getDuplicatePairs().add(new NodePair(node, match));
        }
    }

    /**
     * Precomputes the exact-name, shingle and LSH lookups over the candidates once per dedupe run (upstream
     * {@code _build_candidate_indexes}).
     */
    public static DedupCandidateIndexes buildCandidateIndexes(List<EntityNode> existingNodes) {
        Objects.requireNonNull(existingNodes, "existingNodes");
        Map<String, List<EntityNode>> normalizedExisting = new LinkedHashMap<>();
        Map<String, EntityNode> nodesByUuid = new LinkedHashMap<>();
        Map<String, Set<String>> shinglesByCandidate = new LinkedHashMap<>();
        Map<LshBucketKey, List<String>> lshBuckets = new LinkedHashMap<>();

        for (EntityNode candidate : existingNodes) {
            String normalized = normalizeStringExact(candidate.getName());
            normalizedExisting.computeIfAbsent(normalized, k -> new ArrayList<>()).add(candidate);
            nodesByUuid.put(candidate.getUuid(), candidate);

            Set<String> shingles = cachedShingles(normalizeNameForFuzzy(candidate.getName()));
            shinglesByCandidate.put(candidate.getUuid(), shingles);

            List<LshBand> bands = lshBands(minHashSignature(shingles));
            for (int bandIndex = 0; bandIndex < bands.size(); bandIndex++) {
                lshBuckets.computeIfAbsent(new LshBucketKey(bandIndex, bands.get(bandIndex)), k -> new ArrayList<>())
                        .add(candidate.getUuid());
            }
        }

        return new DedupCandidateIndexes(existingNodes, nodesByUuid, normalizedExisting, shinglesByCandidate,
                lshBuckets);
    }

    /**
     * Resolves nodes deterministically (upstream {@code _resolve_with_similarity}): a unique exact normalised-name
     * match wins; several exact matches, low-entropy names and fuzzy misses go to
     * {@link DedupResolutionState#getUnresolvedIndices()} for the LLM; otherwise the best MinHash/LSH candidate with
     * Jaccard similarity of at least {@link #FUZZY_JACCARD_THRESHOLD} wins.
     *
     * <p>Upstream iterates LSH candidates in Python set order, which varies between runs; here they are visited in
     * bucket order, so among equally similar candidates the first one found wins.
     */
    public static void resolveWithSimilarity(List<EntityNode> extractedNodes, DedupCandidateIndexes indexes,
            DedupResolutionState state) {
        Objects.requireNonNull(extractedNodes, "extractedNodes");
        Objects.requireNonNull(indexes, "indexes");
        Objects.requireNonNull(state, "state");
        for (int idx = 0; idx < extractedNodes.size(); idx++) {
            EntityNode node = extractedNodes.get(idx);
            String normalizedExact = normalizeStringExact(node.getName());
            String normalizedFuzzy = normalizeNameForFuzzy(node.getName());

            List<EntityNode> existingMatches = indexes.getNormalizedExisting().get(normalizedExact);
            if (existingMatches == null) {
                existingMatches = Collections.emptyList();
            }
            if (existingMatches.size() == 1) {
                EntityNode match = promoteResolvedNode(node, existingMatches.get(0));
                commit(state, idx, node, match);
                continue;
            }
            if (existingMatches.size() > 1) {
                state.getUnresolvedIndices().add(idx);
                continue;
            }
            if (!hasHighEntropy(normalizedFuzzy)) {
                state.getUnresolvedIndices().add(idx);
                continue;
            }

            Set<String> shingles = cachedShingles(normalizedFuzzy);
            List<LshBand> bands = lshBands(minHashSignature(shingles));
            Set<String> candidateIds = new LinkedHashSet<>();
            for (int bandIndex = 0; bandIndex < bands.size(); bandIndex++) {
                List<String> bucket = indexes.getLshBuckets().get(new LshBucketKey(bandIndex, bands.get(bandIndex)));
                if (bucket != null) {
                    candidateIds.addAll(bucket);
                }
            }

            EntityNode bestCandidate = null;
            double bestScore = 0.0;
            for (String candidateId : candidateIds) {
                Set<String> candidateShingles = indexes.getShinglesByCandidate().get(candidateId);
                double score = jaccardSimilarity(shingles,
                        candidateShingles == null ? Collections.emptySet() : candidateShingles);
                if (score > bestScore) {
                    bestScore = score;
                    bestCandidate = indexes.getNodesByUuid().get(candidateId);
                }
            }

            if (bestCandidate != null && bestScore >= FUZZY_JACCARD_THRESHOLD) {
                commit(state, idx, node, promoteResolvedNode(node, bestCandidate));
                continue;
            }
            state.getUnresolvedIndices().add(idx);
        }
    }

    private static void commit(DedupResolutionState state, int idx, EntityNode node, EntityNode match) {
        state.getResolvedNodes().set(idx, match);
        state.getUuidMap().put(node.getUuid(), match.getUuid());
        if (!match.getUuid().equals(node.getUuid())) {
            state.getDuplicatePairs().add(new NodePair(node, match));
        }
    }

    /** One LSH band: {@link #MINHASH_BAND_SIZE} consecutive MinHash values (unsigned). */
    public static final class LshBand {
        private final long h0;
        private final long h1;
        private final long h2;
        private final long h3;

        public LshBand(long h0, long h1, long h2, long h3) {
            this.h0 = h0;
            this.h1 = h1;
            this.h2 = h2;
            this.h3 = h3;
        }

        /** The band's hashes in order. */
        public List<Long> getValues() {
            List<Long> values = new ArrayList<>(4);
            values.add(h0);
            values.add(h1);
            values.add(h2);
            values.add(h3);
            return values;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof LshBand)) {
                return false;
            }
            LshBand other = (LshBand) o;
            return h0 == other.h0 && h1 == other.h1 && h2 == other.h2 && h3 == other.h3;
        }

        @Override
        public int hashCode() {
            return Objects.hash(h0, h1, h2, h3);
        }

        @Override
        public String toString() {
            return "(" + Long.toUnsignedString(h0) + ", " + Long.toUnsignedString(h1) + ", "
                    + Long.toUnsignedString(h2) + ", " + Long.toUnsignedString(h3) + ")";
        }
    }

    /** An LSH bucket key: (band index, band). */
    public static final class LshBucketKey {
        private final int bandIndex;
        private final LshBand band;

        public LshBucketKey(int bandIndex, LshBand band) {
            this.bandIndex = bandIndex;
            this.band = Objects.requireNonNull(band, "band");
        }

        public int getBandIndex() {
            return bandIndex;
        }

        public LshBand getBand() {
            return band;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof LshBucketKey)) {
                return false;
            }
            LshBucketKey other = (LshBucketKey) o;
            return bandIndex == other.bandIndex && band.equals(other.band);
        }

        @Override
        public int hashCode() {
            return 31 * bandIndex + band.hashCode();
        }
    }

    /**
     * A node's identity for identity-property deduplication: its type and the values of that type's identity
     * properties, in configured order. Values compare as Python values do ({@code 1 == 1.0 == True}).
     */
    public static final class IdentityKey {
        private final String identityType;
        private final List<Map.Entry<String, Object>> values;

        public IdentityKey(String identityType, List<Map.Entry<String, Object>> values) {
            this.identityType = Objects.requireNonNull(identityType, "identityType");
            this.values = Collections.unmodifiableList(new ArrayList<>(values));
        }

        /** The identity type (an entity label). */
        public String getIdentityType() {
            return identityType;
        }

        /** The property names and normalised values. */
        public List<Map.Entry<String, Object>> getValues() {
            return values;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof IdentityKey)) {
                return false;
            }
            IdentityKey other = (IdentityKey) o;
            if (!identityType.equals(other.identityType) || values.size() != other.values.size()) {
                return false;
            }
            for (int i = 0; i < values.size(); i++) {
                Map.Entry<String, Object> a = values.get(i);
                Map.Entry<String, Object> b = other.values.get(i);
                if (!a.getKey().equals(b.getKey()) || !pyEquals(a.getValue(), b.getValue())) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public int hashCode() {
            int hash = identityType.hashCode();
            for (Map.Entry<String, Object> entry : values) {
                Object value = entry.getValue();
                Double number = asNumber(value);
                int valueHash = value instanceof String ? value.hashCode() : number == null ? 0 : number.hashCode();
                hash = 31 * (31 * hash + entry.getKey().hashCode()) + valueHash;
            }
            return hash;
        }

        @Override
        public String toString() {
            return identityType + values;
        }

        private static boolean pyEquals(Object a, Object b) {
            if (a instanceof String || b instanceof String) {
                return a instanceof String && b instanceof String && a.equals(b);
            }
            if (a instanceof BigInteger && b instanceof BigInteger) {
                return a.equals(b);
            }
            Double na = asNumber(a);
            Double nb = asNumber(b);
            return na != null && nb != null && na.doubleValue() == nb.doubleValue();
        }

        private static Double asNumber(Object value) {
            if (value instanceof Boolean) {
                return ((Boolean) value) ? 1.0 : 0.0;
            }
            if (value instanceof Long) {
                return (double) (Long) value;
            }
            if (value instanceof Double) {
                return (Double) value;
            }
            if (value instanceof BigInteger) {
                return ((BigInteger) value).doubleValue();
            }
            return null;
        }
    }

    /** Precomputed lookups that drive entity deduplication (upstream {@code DedupCandidateIndexes}). */
    public static final class DedupCandidateIndexes {
        private final List<EntityNode> existingNodes;
        private final Map<String, EntityNode> nodesByUuid;
        private final Map<String, List<EntityNode>> normalizedExisting;
        private final Map<String, Set<String>> shinglesByCandidate;
        private final Map<LshBucketKey, List<String>> lshBuckets;

        public DedupCandidateIndexes(List<EntityNode> existingNodes, Map<String, EntityNode> nodesByUuid,
                Map<String, List<EntityNode>> normalizedExisting, Map<String, Set<String>> shinglesByCandidate,
                Map<LshBucketKey, List<String>> lshBuckets) {
            this.existingNodes = Collections.unmodifiableList(new ArrayList<>(existingNodes));
            this.nodesByUuid = Collections.unmodifiableMap(nodesByUuid);
            this.normalizedExisting = Collections.unmodifiableMap(normalizedExisting);
            this.shinglesByCandidate = Collections.unmodifiableMap(shinglesByCandidate);
            this.lshBuckets = Collections.unmodifiableMap(lshBuckets);
        }

        /** The candidates, in order. */
        public List<EntityNode> getExistingNodes() {
            return existingNodes;
        }

        /** Candidates by id. */
        public Map<String, EntityNode> getNodesByUuid() {
            return nodesByUuid;
        }

        /** Candidates by {@link #normalizeStringExact} name. */
        public Map<String, List<EntityNode>> getNormalizedExisting() {
            return normalizedExisting;
        }

        /** Each candidate's fuzzy-name shingles, by id. */
        public Map<String, Set<String>> getShinglesByCandidate() {
            return shinglesByCandidate;
        }

        /** Candidate ids by (band index, band). */
        public Map<LshBucketKey, List<String>> getLshBuckets() {
            return lshBuckets;
        }
    }

    /**
     * Mutable bookkeeping shared by the deterministic and LLM resolution passes (upstream
     * {@code DedupResolutionState}).
     */
    public static final class DedupResolutionState {
        private final List<EntityNode> resolvedNodes;
        private final Map<String, String> uuidMap = new LinkedHashMap<>();
        private final List<Integer> unresolvedIndices = new ArrayList<>();
        private final List<NodePair> duplicatePairs = new ArrayList<>();

        /** Creates a state for {@code count} extracted nodes, none resolved. */
        public DedupResolutionState(int count) {
            resolvedNodes = new ArrayList<>(Collections.nCopies(count, (EntityNode) null));
        }

        /** The resolution of each extracted node, by index; {@code null} while unresolved. Fixed size. */
        public List<EntityNode> getResolvedNodes() {
            return resolvedNodes;
        }

        /** Extracted node id to resolved node id. */
        public Map<String, String> getUuidMap() {
            return uuidMap;
        }

        /** Indexes of extracted nodes left for the LLM. */
        public List<Integer> getUnresolvedIndices() {
            return unresolvedIndices;
        }

        /** (extracted, canonical) pairs for nodes resolved onto another node. */
        public List<NodePair> getDuplicatePairs() {
            return duplicatePairs;
        }
    }
}
