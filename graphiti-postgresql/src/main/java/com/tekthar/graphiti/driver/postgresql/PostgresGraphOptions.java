// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/PostgresGraphOptions.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Settings for the PostgreSQL graph schema. Immutable; build one with {@link #builder()}. Pass the same settings to
 * {@link PostgresDriver} and {@link GraphitiSchemaSql}: they describe one schema.
 */
public final class PostgresGraphOptions {
    /** Upstream's {@code EMBEDDING_DIM}, the default vector size. */
    public static final int DEFAULT_EMBEDDING_DIMENSION = 1024;

    /** The default database schema for the graph tables. */
    public static final String DEFAULT_SCHEMA = "graphiti";

    /**
     * The default text search configuration, {@code simple}: terms are indexed exactly as upstream's Neo4j full-text
     * analyzer makes them (Lucene's standard tokenizer, lower-cased, no stemming, no stop words).
     */
    public static final String SIMPLE_TEXT_SEARCH_CONFIG = "simple";

    /** The default number of rows a bulk save sends per round trip. */
    public static final int DEFAULT_BULK_BATCH_SIZE = 500;

    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,62}$");
    private static final Pattern PREFIX = Pattern.compile("^[A-Za-z0-9_]{0,40}$");
    private static final Pattern CONFIG =
            Pattern.compile("^([A-Za-z_][A-Za-z0-9_]{0,62}\\.)?[A-Za-z_][A-Za-z0-9_]{0,62}$");

    /** The default settings. */
    public static final PostgresGraphOptions DEFAULT = builder().build();

    private final String schema;
    private final String tablePrefix;
    private final int embeddingDimension;
    private final String defaultTextSearchConfig;
    private final Map<String, String> textSearchConfigs;
    private final Function<String, String> textSearchConfigSelector;
    private final boolean approximateVectorSearch;
    private final int bulkBatchSize;

    private PostgresGraphOptions(Builder b) {
        this.schema = b.schema;
        this.tablePrefix = b.tablePrefix;
        this.embeddingDimension = b.embeddingDimension;
        this.defaultTextSearchConfig = b.defaultTextSearchConfig;
        this.textSearchConfigs = b.textSearchConfigs == null ? null
                : Collections.unmodifiableMap(new LinkedHashMap<>(b.textSearchConfigs));
        this.textSearchConfigSelector = b.textSearchConfigSelector;
        this.approximateVectorSearch = b.approximateVectorSearch;
        this.bulkBatchSize = b.bulkBatchSize;
        validate();
    }

    /** A builder with the default settings. */
    public static Builder builder() {
        return new Builder();
    }

    /** A builder starting from these settings. */
    public Builder toBuilder() {
        Builder b = new Builder();
        b.schema = schema;
        b.tablePrefix = tablePrefix;
        b.embeddingDimension = embeddingDimension;
        b.defaultTextSearchConfig = defaultTextSearchConfig;
        b.textSearchConfigs = textSearchConfigs;
        b.textSearchConfigSelector = textSearchConfigSelector;
        b.approximateVectorSearch = approximateVectorSearch;
        b.bulkBatchSize = bulkBatchSize;
        return b;
    }

    /**
     * The database schema that holds the tables. Default {@code graphiti}; a host that keeps the tables in its own
     * schema (for example {@code public}) sets it here. A plain identifier: letters, digits and underscores, not
     * starting with a digit.
     */
    public String getSchema() {
        return schema;
    }

    /**
     * A prefix for every table, index and function name, for example {@code AO_1A2B3C_} or {@code app_graph_}.
     * Default none. Lets a host keep the tables beside its own in one schema. Letters, digits and underscores only, at
     * most 40.
     */
    public String getTablePrefix() {
        return tablePrefix;
    }

    /**
     * The size of the embedding vectors, part of the schema ({@code vector(N)}). Default 1024, upstream's
     * {@code EMBEDDING_DIM}. OpenAI {@code text-embedding-3-small} users typically set 1536. pgvector's HNSW index
     * supports up to 2,000 dimensions.
     */
    public int getEmbeddingDimension() {
        return embeddingDimension;
    }

    /**
     * The PostgreSQL text search configuration ({@code regconfig}) for groups with no entry in
     * {@link #getTextSearchConfigs()} or {@link #getTextSearchConfigSelector()}. Default {@code simple}, upstream's
     * Lucene analysis exactly. Under a language configuration such as {@code english}, {@code german} or
     * {@code arabic}, each term is also stemmed, or dropped as a stop word, by PostgreSQL.
     */
    public String getDefaultTextSearchConfig() {
        return defaultTextSearchConfig;
    }

    /** Text search configurations per group id, or {@code null}. Unmodifiable. */
    public Map<String, String> getTextSearchConfigs() {
        return textSearchConfigs;
    }

    /**
     * Picks the text search configuration for a group id, or returns {@code null} to fall back to
     * {@link #getTextSearchConfigs()} and then {@link #getDefaultTextSearchConfig()}; or {@code null} if not set. It
     * must always give the same answer for a group: rows keep the configuration they were written with.
     */
    public Function<String, String> getTextSearchConfigSelector() {
        return textSearchConfigSelector;
    }

    /**
     * When {@code true}, similarity searches order by pgvector's distance operator so the HNSW indexes can answer them:
     * much faster on large graphs, but approximate, and filters are applied after the index scan, so a selective
     * filter can return fewer results than the limit. When {@code false} (the default), similarity is computed exactly
     * over the filtered rows, as upstream does.
     */
    public boolean isApproximateVectorSearch() {
        return approximateVectorSearch;
    }

    /** How many rows a bulk save sends to the server per round trip. Default 500. */
    public int getBulkBatchSize() {
        return bulkBatchSize;
    }

    /**
     * The text search configuration for a group: the selector's answer, else the per-group entry, else the default.
     *
     * @throws IllegalArgumentException the configuration is not a valid name
     */
    public String resolveTextSearchConfig(String groupId) {
        Objects.requireNonNull(groupId, "groupId");
        String config = textSearchConfigSelector == null ? null : textSearchConfigSelector.apply(groupId);
        if (config == null && textSearchConfigs != null) {
            config = textSearchConfigs.get(groupId);
        }
        if (config == null) {
            config = defaultTextSearchConfig;
        }
        validateTextSearchConfig(config);
        return config;
    }

    private void validate() {
        if (schema == null || !IDENTIFIER.matcher(schema).matches()) {
            throw new IllegalArgumentException("Schema \"" + schema
                    + "\" must contain only letters, digits and underscores and not start with a digit.");
        }
        if (tablePrefix == null || !PREFIX.matcher(tablePrefix).matches()) {
            throw new IllegalArgumentException("TablePrefix \"" + tablePrefix
                    + "\" must contain only letters, digits and underscores (at most 40).");
        }
        validateTextSearchConfig(defaultTextSearchConfig);
        if (textSearchConfigs != null) {
            for (Map.Entry<String, String> entry : textSearchConfigs.entrySet()) {
                Objects.requireNonNull(entry.getKey(), "textSearchConfigs key");
                validateTextSearchConfig(entry.getValue());
            }
        }
        if (embeddingDimension < 1 || embeddingDimension > 16000) {
            throw new IllegalArgumentException("EmbeddingDimension must be between 1 and 16000.");
        }
        if (bulkBatchSize < 1) {
            throw new IllegalArgumentException("BulkBatchSize must be at least 1.");
        }
    }

    private static void validateTextSearchConfig(String config) {
        if (config == null || !CONFIG.matcher(config).matches()) {
            throw new IllegalArgumentException("Text search configuration \"" + config
                    + "\" must be a name such as simple, english or pg_catalog.arabic.");
        }
    }

    @Override
    public String toString() {
        return "PostgresGraphOptions{schema=" + schema + ", tablePrefix=" + tablePrefix + ", embeddingDimension="
                + embeddingDimension + ", defaultTextSearchConfig=" + defaultTextSearchConfig
                + ", approximateVectorSearch=" + approximateVectorSearch + ", bulkBatchSize=" + bulkBatchSize + "}";
    }

    /** Builds {@link PostgresGraphOptions}; {@link #build()} validates. */
    public static final class Builder {
        private String schema = DEFAULT_SCHEMA;
        private String tablePrefix = "";
        private int embeddingDimension = DEFAULT_EMBEDDING_DIMENSION;
        private String defaultTextSearchConfig = SIMPLE_TEXT_SEARCH_CONFIG;
        private Map<String, String> textSearchConfigs;
        private Function<String, String> textSearchConfigSelector;
        private boolean approximateVectorSearch;
        private int bulkBatchSize = DEFAULT_BULK_BATCH_SIZE;

        private Builder() {
        }

        /** See {@link PostgresGraphOptions#getSchema()}. */
        public Builder schema(String value) {
            this.schema = value;
            return this;
        }

        /** See {@link PostgresGraphOptions#getTablePrefix()}. */
        public Builder tablePrefix(String value) {
            this.tablePrefix = value;
            return this;
        }

        /** See {@link PostgresGraphOptions#getEmbeddingDimension()}. */
        public Builder embeddingDimension(int value) {
            this.embeddingDimension = value;
            return this;
        }

        /** See {@link PostgresGraphOptions#getDefaultTextSearchConfig()}. */
        public Builder defaultTextSearchConfig(String value) {
            this.defaultTextSearchConfig = value;
            return this;
        }

        /** See {@link PostgresGraphOptions#getTextSearchConfigs()}; {@code null} for none. */
        public Builder textSearchConfigs(Map<String, String> value) {
            this.textSearchConfigs = value;
            return this;
        }

        /** See {@link PostgresGraphOptions#getTextSearchConfigSelector()}; {@code null} for none. */
        public Builder textSearchConfigSelector(Function<String, String> value) {
            this.textSearchConfigSelector = value;
            return this;
        }

        /** See {@link PostgresGraphOptions#isApproximateVectorSearch()}. */
        public Builder approximateVectorSearch(boolean value) {
            this.approximateVectorSearch = value;
            return this;
        }

        /** See {@link PostgresGraphOptions#getBulkBatchSize()}. */
        public Builder bulkBatchSize(int value) {
            this.bulkBatchSize = value;
            return this;
        }

        /**
         * The settings.
         *
         * @throws IllegalArgumentException a setting is out of range or not a safe identifier
         */
        public PostgresGraphOptions build() {
            return new PostgresGraphOptions(this);
        }
    }
}
