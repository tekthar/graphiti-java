// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/Internal/SearchIndex.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.driver.FullText;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Turns a row's searchable fields into the columns BM25 is scored from. Text is split into terms with
 * {@link FullText#tokenize}, the same analysis as upstream's Lucene indexes and the in-memory driver. Under the
 * {@code simple} configuration (the default) those terms are indexed as they are; under any other configuration each
 * term is normalised by PostgreSQL with {@code to_tsvector(config, term)}, which stems it or drops it as a stop word
 * (and may split it into several lexemes). Queries are normalised the same way, with {@link #normalise}.
 */
final class SearchIndex {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Bits per field in a packed term frequency: {@code search_terms} maps each term to
     * {@code tf(field 0) | tf(field 1) << 20 | tf(field 2) << 40}.
     */
    static final int FREQUENCY_BITS = 20;

    /** The largest frequency a field can record. */
    static final int MAX_FREQUENCY = (1 << FREQUENCY_BITS) - 1;

    /** The searchable columns of each table, in field order. */
    static final Map<String, List<String>> COLUMNS;

    static {
        Map<String, List<String>> columns = new LinkedHashMap<>();
        columns.put(SqlNames.ENTITIES, Arrays.asList("name", "summary"));
        columns.put(SqlNames.ENTITY_EDGES, Arrays.asList("name", "fact"));
        columns.put(SqlNames.EPISODES, Arrays.asList("content", "source", "source_description"));
        columns.put(SqlNames.COMMUNITIES, Collections.singletonList("name"));
        COLUMNS = Collections.unmodifiableMap(columns);
    }

    private SearchIndex() {
    }

    /** A row's full-text columns. */
    static final class Document {
        final String terms;
        final List<String> keys;
        final int[] lengths;

        Document(String terms, List<String> keys, int[] lengths) {
            this.terms = terms;
            this.keys = keys;
            this.lengths = lengths;
        }
    }

    /** One row to analyse: its configuration and its fields. */
    static final class Row {
        final String config;
        final List<String> fields;

        Row(String config, List<String> fields) {
            this.config = config;
            this.fields = fields;
        }
    }

    /** A field-qualified term, {@code field:term} (field from 0), as {@code search_keys} holds them. */
    static String key(int field, String term) {
        return field + ":" + term;
    }

    /** SQL reading field {@code field} (from 0) of a packed frequency ({@code jsonb}). */
    static String frequencySql(String packed, int field) {
        return field == 0
                ? "((" + packed + ")::bigint & " + MAX_FREQUENCY + ")"
                : "(((" + packed + ")::bigint >> " + (FREQUENCY_BITS * field) + ") & " + MAX_FREQUENCY + ")";
    }

    static List<String> fields(EntityNode n) {
        return Arrays.asList(n.getName(), n.getSummary());
    }

    static List<String> fields(EntityEdge e) {
        return Arrays.asList(e.getName(), e.getFact());
    }

    static List<String> fields(EpisodicNode e) {
        return Arrays.asList(e.getContent(), e.getSource().toStorageName(), e.getSourceDescription());
    }

    static List<String> fields(CommunityNode c) {
        return Collections.singletonList(c.getName());
    }

    /** Whether a configuration name is PostgreSQL's {@code simple}, under which terms are kept as they are. */
    static boolean isSimple(String config) {
        return PostgresGraphOptions.SIMPLE_TEXT_SEARCH_CONFIG.equals(canonicalConfig(config));
    }

    /** A configuration name without the {@code pg_catalog} schema, lower-cased. */
    static String canonicalConfig(String config) {
        String name = config.toLowerCase(Locale.ROOT);
        return name.startsWith("pg_catalog.") ? name.substring("pg_catalog.".length()) : name;
    }

    /**
     * The full-text columns of each row. Asks PostgreSQL to normalise the terms of rows that use a language
     * configuration (one round trip); rows under {@code simple} need none.
     */
    static List<Document> analyze(Connection connection, List<Row> rows) throws SQLException {
        List<List<List<String>>> tokens = new ArrayList<>(rows.size());
        List<ConfigToken> pairs = new ArrayList<>();
        for (Row row : rows) {
            List<List<String>> fieldTokens = new ArrayList<>(row.fields.size());
            for (String field : row.fields) {
                fieldTokens.add(FullText.tokenize(field));
            }
            tokens.add(fieldTokens);
            if (!isSimple(row.config)) {
                for (List<String> field : fieldTokens) {
                    for (String token : field) {
                        pairs.add(new ConfigToken(row.config, token));
                    }
                }
            }
        }
        Map<ConfigToken, List<String>> lexemes = normalise(connection, pairs);

        List<Document> documents = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            String config = rows.get(i).config;
            List<List<String>> fields;
            if (isSimple(config)) {
                fields = tokens.get(i);
            } else {
                fields = new ArrayList<>();
                for (List<String> field : tokens.get(i)) {
                    List<String> normalised = new ArrayList<>();
                    for (String token : field) {
                        normalised.addAll(lexemes.get(new ConfigToken(config, token)));
                    }
                    fields.add(normalised);
                }
            }
            documents.add(document(fields));
        }
        return documents;
    }

    private static Document document(List<List<String>> fields) {
        Map<String, int[]> frequencies = new LinkedHashMap<>();
        for (int f = 0; f < fields.size(); f++) {
            for (String term : fields.get(f)) {
                int[] counts = frequencies.get(term);
                if (counts == null) {
                    counts = new int[fields.size()];
                    frequencies.put(term, counts);
                }
                counts[f]++;
            }
        }

        Map<String, Long> packed = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, int[]> entry : frequencies.entrySet()) {
            long value = 0L;
            int[] counts = entry.getValue();
            for (int f = 0; f < counts.length; f++) {
                value |= (long) Math.min(counts[f], MAX_FREQUENCY) << (FREQUENCY_BITS * f);
            }
            packed.put(entry.getKey(), value);
            for (int f = 0; f < counts.length; f++) {
                if (counts[f] > 0) {
                    keys.add(key(f, entry.getKey()));
                }
            }
        }

        int[] lengths = new int[fields.size()];
        for (int f = 0; f < fields.size(); f++) {
            lengths[f] = fields.get(f).size();
        }

        try {
            return new Document(MAPPER.writeValueAsString(packed), keys, lengths);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A (configuration, token) pair. */
    static final class ConfigToken {
        final String config;
        final String token;

        ConfigToken(String config, String token) {
            this.config = config;
            this.token = token;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof ConfigToken && ((ConfigToken) o).config.equals(config)
                    && ((ConfigToken) o).token.equals(token);
        }

        @Override
        public int hashCode() {
            return Objects.hash(config, token);
        }
    }

    /**
     * Each (configuration, token) pair's lexemes under that language configuration: what
     * {@code to_tsvector(config, token)} yields, in text order, a lexeme repeated as often as it occurs (none for a
     * stop word). One round trip; none when there are no pairs.
     */
    static Map<ConfigToken, List<String>> normalise(Connection connection, List<ConfigToken> pairs)
            throws SQLException {
        Map<ConfigToken, List<String>> lexemes = new LinkedHashMap<>();
        for (ConfigToken pair : pairs) {
            lexemes.putIfAbsent(pair, new ArrayList<>());
        }
        if (lexemes.isEmpty()) {
            return lexemes;
        }

        List<ConfigToken> keys = new ArrayList<>(lexemes.keySet());
        List<String> configs = new ArrayList<>(keys.size());
        List<String> tokens = new ArrayList<>(keys.size());
        for (ConfigToken key : keys) {
            configs.add(key.config);
            tokens.add(key.token);
        }
        List<Object[]> rows = Jdbc.query(connection,
                "SELECT p.i::int, l.lexeme FROM unnest(CAST(? AS text[]), CAST(? AS text[])) WITH ORDINALITY "
                        + "AS p(cfg, tok, i) "
                        + "CROSS JOIN LATERAL unnest(to_tsvector(CAST(p.cfg AS regconfig), p.tok)) AS l "
                        + "CROSS JOIN LATERAL unnest(l.positions) AS x(pos) ORDER BY p.i, x.pos",
                r -> new Object[] {r.getInt(1), r.getString(2)},
                Param.textArray(configs), Param.textArray(tokens));
        for (Object[] row : rows) {
            lexemes.get(keys.get((Integer) row[0] - 1)).add((String) row[1]);
        }
        return lexemes;
    }
}
