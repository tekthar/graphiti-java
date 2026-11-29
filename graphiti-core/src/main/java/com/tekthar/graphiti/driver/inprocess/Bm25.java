// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/Bm25.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.inprocess;

import com.tekthar.graphiti.driver.FullText;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Okapi BM25 ranking over several text fields, the way Lucene (and so upstream's Neo4j full-text indexes) ranks a
 * query without field names: each query term is scored against each field with that field's own statistics, and the
 * scores are summed. A record matches when it contains at least one query term.
 *
 * <p>Reusable by any driver that runs keyword search in process (the in-memory driver, or a driver whose backend has
 * no full-text index).
 */
public final class Bm25 {
    /** Term frequency saturation, Lucene's default. */
    public static final double K1 = FullText.K1;

    /** Length normalisation, Lucene's default. */
    public static final double B = FullText.B;

    private Bm25() {
    }

    /** Splits text into lower-case terms; see {@link FullText#tokenize}. */
    public static List<String> tokenize(String text) {
        return FullText.tokenize(text);
    }

    /**
     * Scores {@code corpus} against {@code query} and returns the matching records that pass {@code include}, best
     * first (ties by id, {@link String#compareTo} order), at most {@code limit}.
     *
     * @param query the query text
     * @param corpus every record of the type, which sets the collection statistics, as a Lucene index covers every
     *     group
     * @param uuidOf the record's id
     * @param fields the record's indexed fields (the same number for every record; {@code null} entries are empty)
     * @param include group and search filters; excluded records still count in the statistics
     * @param limit the maximum number of results
     */
    public static <T> List<T> search(String query, Collection<? extends T> corpus, Function<? super T, String> uuidOf,
            Function<? super T, ? extends List<String>> fields, Predicate<? super T> include, int limit) {
        Objects.requireNonNull(corpus, "corpus");
        List<String> queryTerms = tokenize(query);
        if (queryTerms.isEmpty() || limit <= 0 || corpus.isEmpty()) {
            return new ArrayList<>();
        }

        List<T> items = new ArrayList<>(corpus);
        List<FieldTerms[]> documents = new ArrayList<>(items.size());
        for (T item : items) {
            List<String> texts = fields.apply(item);
            FieldTerms[] counted = new FieldTerms[texts.size()];
            for (int f = 0; f < counted.length; f++) {
                counted[f] = count(texts.get(f));
            }
            documents.add(counted);
        }
        int fieldCount = documents.get(0).length;

        // Per-field collection statistics: documents with at least one term, total length, document frequency.
        int[] docCount = new int[fieldCount];
        long[] totalLength = new long[fieldCount];
        List<Map<String, Integer>> docFrequency = new ArrayList<>(fieldCount);
        for (int f = 0; f < fieldCount; f++) {
            docFrequency.add(new HashMap<>());
        }

        Set<String> distinctQueryTerms = new LinkedHashSet<>(queryTerms);
        for (FieldTerms[] docFields : documents) {
            for (int f = 0; f < fieldCount; f++) {
                FieldTerms field = docFields[f];
                if (field.length == 0) {
                    continue;
                }

                docCount[f]++;
                totalLength[f] += field.length;
                for (String term : distinctQueryTerms) {
                    if (field.frequencies.containsKey(term)) {
                        docFrequency.get(f).merge(term, 1, Integer::sum);
                    }
                }
            }
        }

        List<Scored<T>> scored = new ArrayList<>();
        for (int d = 0; d < items.size(); d++) {
            T item = items.get(d);
            FieldTerms[] docFields = documents.get(d);
            double score = 0.0;
            boolean matched = false;
            for (int f = 0; f < fieldCount; f++) {
                FieldTerms field = docFields[f];
                if (field.length == 0) {
                    continue;
                }

                double averageLength = (double) totalLength[f] / docCount[f];
                for (String term : queryTerms) {
                    Integer tf = field.frequencies.get(term);
                    if (tf == null) {
                        continue;
                    }

                    matched = true;
                    int df = docFrequency.get(f).get(term);
                    double idf = Math.log(1 + ((docCount[f] - df + 0.5) / (df + 0.5)));
                    double norm = K1 * (1 - B + (B * field.length / averageLength));
                    score += idf * (tf * (K1 + 1)) / (tf + norm);
                }
            }

            if (matched && include.test(item)) {
                scored.add(new Scored<>(item, uuidOf.apply(item), score));
            }
        }

        return Scored.top(scored, limit);
    }

    private static FieldTerms count(String text) {
        List<String> terms = tokenize(text);
        Map<String, Integer> frequencies = new HashMap<>();
        for (String term : terms) {
            frequencies.merge(term, 1, Integer::sum);
        }
        return new FieldTerms(terms.size(), frequencies);
    }

    private static final class FieldTerms {
        final int length;
        final Map<String, Integer> frequencies;

        FieldTerms(int length, Map<String, Integer> frequencies) {
            this.length = length;
            this.frequencies = frequencies;
        }
    }

    /** A record with its id and score; sorts best first, ties by id. */
    static final class Scored<T> {
        final T item;
        final String uuid;
        final double score;

        Scored(T item, String uuid, double score) {
            this.item = item;
            this.uuid = uuid;
            this.score = score;
        }

        static <T> List<T> top(List<Scored<T>> scored, int limit) {
            Collections.sort(scored, Comparator.<Scored<T>>comparingDouble(s -> s.score).reversed()
                    .thenComparing(s -> s.uuid));
            List<T> result = new ArrayList<>(Math.min(limit, scored.size()));
            for (Scored<T> s : scored) {
                if (result.size() >= limit) {
                    break;
                }
                result.add(s.item);
            }
            return result;
        }
    }
}
