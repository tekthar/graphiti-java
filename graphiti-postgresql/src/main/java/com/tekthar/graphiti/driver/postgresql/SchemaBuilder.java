// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/Internal/SchemaBuilder.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Creates the schema: the statements of {@link GraphitiSchemaSql#createSchema}, plus what an upgrade needs. Idempotent:
 * missing tables are created (with their indexes), plus indexes and full-text columns a newer version added to
 * existing tables, whose rows are then indexed. Runs in one transaction under an advisory lock (the same key as
 * graphiti-net's), so concurrent callers, Java or .NET, do not race.
 */
final class SchemaBuilder {
    private SchemaBuilder() {
    }

    static void ensureSchema(DriverCore core, boolean deleteExisting) {
        core.inTransaction(connection -> {
            run(core, connection, deleteExisting);
            return null;
        });
    }

    private static void run(DriverCore core, Connection connection, boolean deleteExisting) throws SQLException {
        SqlNames names = core.names();
        PostgresGraphOptions options = core.options();

        // One lock for every schema: CREATE EXTENSION itself is not safe to run concurrently.
        Jdbc.execute(connection, GraphitiSchemaSql.SCHEMA_LOCK);
        Jdbc.execute(connection, "CREATE EXTENSION IF NOT EXISTS vector");

        if (deleteExisting) {
            Jdbc.execute(connection, GraphitiSchemaSql.dropTablesStatement(names));
        }

        Jdbc.execute(connection, GraphitiSchemaSql.createSchemaStatement(names));

        Set<String> existing = new HashSet<>(Jdbc.query(connection,
                "SELECT table_name::text FROM information_schema.tables WHERE table_schema = ?",
                r -> r.getString(1), Param.text(names.schema())));

        // Tables from before BM25 ranking: swap the generated tsvector for the term columns, filled in below.
        Set<String> searchColumns = new HashSet<>(Jdbc.query(connection,
                "SELECT table_name::text || '.' || column_name::text FROM information_schema.columns "
                        + "WHERE table_schema = ? AND column_name IN ('search_keys', 'search_vector')",
                r -> r.getString(1), Param.text(names.schema())));
        List<String> searchable = new ArrayList<>();
        for (String table : SearchIndex.COLUMNS.keySet()) {
            if (existing.contains(names.name(table))) {
                searchable.add(table);
            }
        }
        for (String table : searchable) {
            if (searchColumns.contains(names.name(table) + ".search_vector")) {
                Jdbc.execute(connection, "ALTER TABLE " + names.table(table) + " DROP COLUMN search_vector");
            }
            if (!searchColumns.contains(names.name(table) + ".search_keys")) {
                Jdbc.execute(connection, "ALTER TABLE " + names.table(table)
                        + " ADD COLUMN IF NOT EXISTS search_terms jsonb, ADD COLUMN IF NOT EXISTS search_keys text[], "
                        + "ADD COLUMN IF NOT EXISTS search_lengths integer[]");
                Jdbc.execute(connection, "UPDATE " + names.table(table) + " SET search_lengths = NULL");
            }
        }

        // Missing tables, and missing indexes (of new tables, or a newer version's on existing tables).
        for (String table : SqlNames.ALL_TABLES) {
            if (!existing.contains(names.name(table))) {
                Jdbc.execute(connection, GraphitiSchemaSql.createTable(names, options, table));
            }
        }
        for (String table : SqlNames.ALL_TABLES) {
            for (GraphitiSchemaSql.Index index : GraphitiSchemaSql.indexes(names, table)) {
                Jdbc.execute(connection, index.sql);
            }
        }

        for (String table : searchable) {
            indexUnindexedRows(core, connection, table);
        }

        for (String statement : GraphitiSchemaSql.searchStatisticsStatements(names)) {
            Jdbc.execute(connection, statement);
        }
    }

    /**
     * Computes the full-text columns of rows that have none: rows from before BM25 ranking, or rows written outside
     * the driver.
     */
    private static void indexUnindexedRows(DriverCore core, Connection connection, String table) throws SQLException {
        List<String> columns = SearchIndex.COLUMNS.get(table);
        String t = core.names().table(table);
        String select = "SELECT uuid, group_id, " + String.join(", ", columns) + " FROM " + t
                + " WHERE search_lengths IS NULL ORDER BY uuid LIMIT " + core.options().getBulkBatchSize();
        while (true) {
            List<Object[]> rows = Jdbc.query(connection, select, r -> {
                List<String> fields = new ArrayList<>();
                for (int i = 0; i < columns.size(); i++) {
                    fields.add(r.getString(3 + i));
                }
                return new Object[] {r.getString(1), r.getString(2), fields};
            });
            if (rows.isEmpty()) {
                return;
            }

            List<SearchIndex.Row> analyzed = new ArrayList<>();
            for (Object[] row : rows) {
                @SuppressWarnings("unchecked")
                List<String> fields = (List<String>) row[2];
                analyzed.add(new SearchIndex.Row(core.options().resolveTextSearchConfig((String) row[1]), fields));
            }
            List<SearchIndex.Document> documents = SearchIndex.analyze(connection, analyzed);
            try (PreparedStatement update = connection.prepareStatement("UPDATE " + t
                    + " SET search_terms = CAST(? AS jsonb), search_keys = ?, search_lengths = ? WHERE uuid = ?")) {
                for (int i = 0; i < rows.size(); i++) {
                    SearchIndex.Document d = documents.get(i);
                    Jdbc.bind(connection, update, Param.text(d.terms), Param.textArray(d.keys),
                            Param.intArray(d.lengths), Param.text((String) rows.get(i)[0]));
                    update.addBatch();
                }
                update.executeBatch();
            }
        }
    }
}
