// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/GraphitiSchemaSql.cs and GraphitiModelBuilderExtensions.cs
// (no upstream counterpart): graphiti-net derives the table DDL from its EF Core model; here it is written out.

package com.tekthar.graphiti.driver.postgresql;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The SQL of graphiti-java's PostgreSQL schema, for hosts that manage their schema with a migration tool (Flyway,
 * Liquibase, a plugin upgrade task) instead of {@code graphOps().buildIndicesAndConstraints}.
 *
 * <p>{@link #createSchema} gives every statement, in order: the {@code vector} extension, the schema, the nine tables,
 * their indexes, and the full-text statistics ({@link #searchStatistics}). Every statement is idempotent
 * ({@code IF NOT EXISTS}, {@code CREATE OR REPLACE}), so the whole list may run again, for example as a repeatable
 * migration. The tables are the same as graphiti-net's (same names, columns, types and indexes), so one database can be
 * shared by both.
 */
public final class GraphitiSchemaSql {
    private static final List<String> OPERATIONS = Collections.unmodifiableList(
            Arrays.asList("insert", "update", "delete"));

    /** The most searchable fields any table has. */
    static final int MAX_FIELDS = 3;

    /** The full-text statistics table. */
    static final String STATISTICS_TABLE = "search_statistics";

    /** The advisory lock that serialises schema builds, shared with graphiti-net. */
    static final String SCHEMA_LOCK = "SELECT pg_advisory_xact_lock(hashtext('graphiti-net schema'))";

    private GraphitiSchemaSql() {
    }

    /**
     * Every statement that creates (or completes) the schema: extension, schema, tables, indexes and full-text
     * statistics. Idempotent. The role running it must be allowed to create the {@code vector} extension, unless it
     * already exists, and to create the schema, unless it already exists.
     *
     * @param options the same settings as the driver's
     * @return the statements, in order, without trailing semicolons
     */
    public static List<String> createSchema(PostgresGraphOptions options) {
        Objects.requireNonNull(options, "options");
        SqlNames names = new SqlNames(options);
        List<String> statements = new ArrayList<>();
        statements.add("CREATE EXTENSION IF NOT EXISTS vector");
        statements.add(createSchemaStatement(names));
        for (String table : SqlNames.ALL_TABLES) {
            statements.add(createTable(names, options, table));
        }
        for (String table : SqlNames.ALL_TABLES) {
            for (Index index : indexes(names, table)) {
                statements.add(index.sql);
            }
        }
        statements.addAll(searchStatisticsStatements(names));
        return statements;
    }

    /** {@link #createSchema} as one script, statements separated by {@code ;} and a newline. */
    public static String createSchemaScript(PostgresGraphOptions options) {
        return script(createSchema(options));
    }

    /**
     * Statements that drop the graph tables and the full-text statistics table ({@code CASCADE}), for a migration
     * that removes graphiti. All graph data is lost. The schema and the extension are left.
     */
    public static List<String> dropTables(PostgresGraphOptions options) {
        Objects.requireNonNull(options, "options");
        SqlNames names = new SqlNames(options);
        List<String> statements = new ArrayList<>();
        statements.add(dropTablesStatement(names));
        for (String operation : OPERATIONS) {
            statements.add("DROP FUNCTION IF EXISTS " + statisticsFunction(names, operation) + "()");
        }
        return statements;
    }

    /**
     * Creates (or updates) the full-text collection statistics: a {@code search_statistics} table, the triggers that
     * keep it up to date as the searchable tables change, and a fresh count of the rows already there. BM25 ranking
     * reads it for each field's document count and average length. Idempotent: run it after the statements that
     * create the graph tables, and again after anything that recreates them. Part of {@link #createSchema}, and run by
     * {@code buildIndicesAndConstraints}. graphiti-net's {@code GraphitiSchemaSql.SearchStatistics}.
     *
     * @param options the same settings as the driver's
     * @return the SQL script
     */
    public static String searchStatistics(PostgresGraphOptions options) {
        Objects.requireNonNull(options, "options");
        return script(searchStatisticsStatements(new SqlNames(options)));
    }

    // ----- Package-private pieces, used by SchemaBuilder -----

    static String script(List<String> statements) {
        StringBuilder sb = new StringBuilder();
        for (String statement : statements) {
            sb.append(statement).append(";\n");
        }
        return sb.toString();
    }

    /** Creates the schema if it does not exist, without needing the database's CREATE privilege when it does. */
    static String createSchemaStatement(SqlNames names) {
        return "DO $graphiti$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = '" + names.schema()
                + "') THEN CREATE SCHEMA " + names.quotedSchema() + "; END IF; END $graphiti$";
    }

    static String dropTablesStatement(SqlNames names) {
        List<String> tables = new ArrayList<>();
        for (String table : SqlNames.ALL_TABLES) {
            tables.add(names.table(table));
        }
        tables.add(names.table(STATISTICS_TABLE));
        return "DROP TABLE IF EXISTS " + String.join(", ", tables) + " CASCADE";
    }

    /** {@code CREATE TABLE IF NOT EXISTS} for one graph table. */
    static String createTable(SqlNames names, PostgresGraphOptions options, String table) {
        String vector = "vector(" + options.getEmbeddingDimension() + ")";
        List<String> columns = new ArrayList<>();
        // Byte-order collation on ids, so uuid ordering and cursors are ordinal, as the driver contract requires.
        columns.add("uuid text COLLATE \"C\" NOT NULL");
        columns.add("group_id text NOT NULL");
        columns.add("created_at timestamp with time zone NOT NULL");
        boolean node = SqlNames.NODE_TABLES.contains(table);
        if (node) {
            columns.add("name text NOT NULL");
            columns.add("labels text[] NOT NULL");
        } else {
            columns.add("source_node_uuid text COLLATE \"C\" NOT NULL");
            columns.add("target_node_uuid text COLLATE \"C\" NOT NULL");
        }

        switch (table) {
            case SqlNames.EPISODES:
                columns.add("source text NOT NULL");
                columns.add("source_description text NOT NULL");
                columns.add("content text NOT NULL");
                columns.add("valid_at timestamp with time zone NOT NULL");
                columns.add("entity_edges text[] NOT NULL");
                columns.add("episode_metadata jsonb");
                break;
            case SqlNames.ENTITIES:
                columns.add("summary text NOT NULL");
                columns.add("attributes jsonb NOT NULL");
                columns.add("name_embedding " + vector);
                break;
            case SqlNames.COMMUNITIES:
                columns.add("summary text NOT NULL");
                columns.add("name_embedding " + vector);
                break;
            case SqlNames.SAGAS:
                columns.add("summary text NOT NULL");
                columns.add("first_episode_uuid text COLLATE \"C\"");
                columns.add("last_episode_uuid text COLLATE \"C\"");
                columns.add("last_summarized_at timestamp with time zone");
                columns.add("last_summarized_episode_valid_at timestamp with time zone");
                break;
            case SqlNames.ENTITY_EDGES:
                columns.add("name text NOT NULL");
                columns.add("fact text NOT NULL");
                columns.add("fact_embedding " + vector);
                columns.add("episodes text[] NOT NULL");
                columns.add("expired_at timestamp with time zone");
                columns.add("valid_at timestamp with time zone");
                columns.add("invalid_at timestamp with time zone");
                columns.add("reference_time timestamp with time zone");
                columns.add("attributes jsonb NOT NULL");
                break;
            default:
                break;
        }

        if (SearchIndex.COLUMNS.containsKey(table)) {
            // The full-text columns; see the PostgreSQL storage guide.
            columns.add("text_search_config regconfig NOT NULL DEFAULT ('"
                    + PostgresGraphOptions.SIMPLE_TEXT_SEARCH_CONFIG + "'::regconfig)");
            columns.add("search_terms jsonb");
            columns.add("search_keys text[]");
            columns.add("search_lengths integer[]");
        }

        columns.add("CONSTRAINT " + SqlNames.quote("pk_" + names.name(table)) + " PRIMARY KEY (uuid)");
        return "CREATE TABLE IF NOT EXISTS " + names.table(table) + " (\n    " + String.join(",\n    ", columns)
                + "\n)";
    }

    /** An index: its name and its {@code CREATE INDEX IF NOT EXISTS} statement. */
    static final class Index {
        final String name;
        final String sql;

        Index(String name, String sql) {
            this.name = name;
            this.sql = sql;
        }
    }

    /** The indexes of one graph table (the primary key's aside). */
    static List<Index> indexes(SqlNames names, String table) {
        String t = names.name(table);
        List<Index> result = new ArrayList<>();
        result.add(index(names, table, "ix_" + t + "_group_id", "(group_id)"));
        switch (table) {
            case SqlNames.EPISODES:
                result.add(index(names, table, "ix_" + t + "_search_keys", "USING gin (search_keys)"));
                result.add(index(names, table, "ix_" + t + "_group_id_valid_at", "(group_id, valid_at)"));
                result.add(index(names, table, "ix_" + t + "_created_at", "(created_at)"));
                break;
            case SqlNames.ENTITIES:
                result.add(index(names, table, "ix_" + t + "_search_keys", "USING gin (search_keys)"));
                // Exact-name lookups (getByNames) are always scoped by group.
                result.add(index(names, table, "ix_" + t + "_group_id_name", "(group_id, name)"));
                result.add(index(names, table, "ix_" + t + "_created_at", "(created_at)"));
                result.add(index(names, table, "ix_" + t + "_labels", "USING gin (labels)"));
                // Containment (@>) lookups by attribute values (getByAttributeValues).
                result.add(index(names, table, "ix_" + t + "_attributes", "USING gin (attributes jsonb_path_ops)"));
                result.add(index(names, table, "ix_" + t + "_name_embedding",
                        "USING hnsw (name_embedding vector_cosine_ops)"));
                break;
            case SqlNames.COMMUNITIES:
                result.add(index(names, table, "ix_" + t + "_search_keys", "USING gin (search_keys)"));
                result.add(index(names, table, "ix_" + t + "_name_embedding",
                        "USING hnsw (name_embedding vector_cosine_ops)"));
                break;
            case SqlNames.SAGAS:
                result.add(index(names, table, "ix_" + t + "_group_id_name", "(group_id, name)"));
                break;
            default:
                // Edge tables.
                result.add(index(names, table, "ix_" + t + "_source_target", "(source_node_uuid, target_node_uuid)"));
                result.add(index(names, table, "ix_" + t + "_target", "(target_node_uuid)"));
                if (SqlNames.ENTITY_EDGES.equals(table)) {
                    result.add(index(names, table, "ix_" + t + "_search_keys", "USING gin (search_keys)"));
                    result.add(index(names, table, "ix_" + t + "_name", "(name)"));
                    result.add(index(names, table, "ix_" + t + "_created_at", "(created_at)"));
                    result.add(index(names, table, "ix_" + t + "_valid_at", "(valid_at)"));
                    result.add(index(names, table, "ix_" + t + "_invalid_at", "(invalid_at)"));
                    result.add(index(names, table, "ix_" + t + "_expired_at", "(expired_at)"));
                    result.add(index(names, table, "ix_" + t + "_fact_embedding",
                            "USING hnsw (fact_embedding vector_cosine_ops)"));
                }
                break;
        }
        return result;
    }

    private static Index index(SqlNames names, String table, String name, String definition) {
        return new Index(name, "CREATE INDEX IF NOT EXISTS " + SqlNames.quote(name) + " ON " + names.table(table)
                + " " + definition);
    }

    // ----- Full-text statistics (graphiti-net's SearchStatisticsSql) -----
    //
    // The collection statistics BM25 needs (per field: how many rows have any term, and their total length), kept by
    // statement-level triggers so a search reads a few rows instead of scanning a table. Writers only ever insert
    // delta rows, so concurrent writes never wait on each other; now and then a trigger folds a table's deltas into
    // one row, under a try-lock so it never waits either. The deltas are written in the writer's transaction, so every
    // snapshot sees statistics that match exactly the rows it sees.

    /** The number of triggers a complete installation has. */
    static int triggerCount() {
        return SearchIndex.COLUMNS.size() * OPERATIONS.size();
    }

    static String triggerName(String operation) {
        return "graphiti_search_statistics_" + operation;
    }

    /** The advisory lock key that serialises folding a table's deltas. */
    static String lockKey(SqlNames names, String table) {
        return "hashtext('" + names.schema() + "." + names.name(table) + " search statistics')";
    }

    private static String statisticsFunction(SqlNames names, String operation) {
        return names.quotedSchema() + "." + SqlNames.quote(names.prefix() + "search_statistics_" + operation);
    }

    static List<String> searchStatisticsStatements(SqlNames names) {
        String stats = names.table(STATISTICS_TABLE);
        String docs = fieldList("docs%d");
        String lengths = fieldList("length%d");
        List<String> sql = new ArrayList<>();
        sql.add("CREATE TABLE IF NOT EXISTS " + stats + " (table_name text NOT NULL, "
                + fieldList("docs%d bigint NOT NULL DEFAULT 0") + ", " + fieldList("length%d bigint NOT NULL DEFAULT 0")
                + ")");
        sql.add("CREATE INDEX IF NOT EXISTS " + SqlNames.quote("ix_" + names.name(STATISTICS_TABLE) + "_table_name")
                + " ON " + stats + " (table_name)");

        for (String operation : OPERATIONS) {
            String function = statisticsFunction(names, operation);
            StringBuilder body = new StringBuilder("BEGIN\n");
            if (!"delete".equals(operation)) {
                body.append(delta(stats, "new_rows", "", docs, lengths));
            }
            if (!"insert".equals(operation)) {
                body.append(delta(stats, "old_rows", "-", docs, lengths));
            }

            // Fold the deltas now and then, so a search sums only a few rows.
            body.append("IF random() < 0.03 AND pg_try_advisory_xact_lock(")
                    .append("hashtext(TG_TABLE_SCHEMA || '.' || TG_TABLE_NAME || ' search statistics')) THEN\n")
                    .append("WITH d AS (DELETE FROM ").append(stats)
                    .append(" WHERE table_name = TG_TABLE_NAME RETURNING *) ")
                    .append("INSERT INTO ").append(stats).append(" (table_name, ").append(docs).append(", ")
                    .append(lengths).append(") SELECT TG_TABLE_NAME, ")
                    .append(fieldList("sum(d.docs%d)")).append(", ").append(fieldList("sum(d.length%d)"))
                    .append(" FROM d HAVING count(*) > 0;\nEND IF;\nRETURN NULL;\nEND;");
            sql.add("CREATE OR REPLACE FUNCTION " + function + "() RETURNS trigger LANGUAGE plpgsql AS $graphiti$\n"
                    + body + "\n$graphiti$");

            for (String table : SearchIndex.COLUMNS.keySet()) {
                String transition;
                switch (operation) {
                    case "insert":
                        transition = "NEW TABLE AS new_rows";
                        break;
                    case "update":
                        transition = "OLD TABLE AS old_rows NEW TABLE AS new_rows";
                        break;
                    default:
                        transition = "OLD TABLE AS old_rows";
                        break;
                }
                sql.add("DROP TRIGGER IF EXISTS " + triggerName(operation) + " ON " + names.table(table));
                sql.add("CREATE TRIGGER " + triggerName(operation) + " AFTER " + operation.toUpperCase(Locale.ROOT)
                        + " ON " + names.table(table) + " REFERENCING " + transition + " FOR EACH STATEMENT "
                        + "EXECUTE FUNCTION " + function + "()");
            }
        }

        // Count what is already there, replacing every delta, in one snapshot.
        for (String table : SearchIndex.COLUMNS.keySet()) {
            sql.add("SELECT pg_advisory_xact_lock(" + lockKey(names, table) + ")");
            sql.add("WITH d AS (DELETE FROM " + stats + " WHERE table_name = '" + names.name(table) + "') "
                    + "INSERT INTO " + stats + " (table_name, " + docs + ", " + lengths + ") SELECT '"
                    + names.name(table) + "', " + sums("r", "") + " FROM " + names.table(table) + " AS r");
        }
        return sql;
    }

    private static String fieldList(String format) {
        List<String> parts = new ArrayList<>();
        for (int f = 1; f <= MAX_FIELDS; f++) {
            parts.add(String.format(Locale.ROOT, format, f));
        }
        return String.join(", ", parts);
    }

    private static String delta(String stats, String rows, String sign, String docs, String lengths) {
        return "INSERT INTO " + stats + " (table_name, " + docs + ", " + lengths + ") SELECT TG_TABLE_NAME, "
                + sums("r", sign) + " FROM " + rows + " AS r HAVING count(r.search_lengths) > 0;\n";
    }

    private static String sums(String alias, String sign) {
        List<String> parts = new ArrayList<>();
        for (int f = 1; f <= MAX_FIELDS; f++) {
            parts.add(sign + "count(*) FILTER (WHERE " + alias + ".search_lengths[" + f + "] > 0)");
        }
        for (int f = 1; f <= MAX_FIELDS; f++) {
            parts.add(sign + "coalesce(sum(" + alias + ".search_lengths[" + f + "]), 0)");
        }
        return String.join(", ", parts);
    }
}
