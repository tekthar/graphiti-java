// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Acceptance.Tests/Harness.cs (the Postgres class; no upstream
// counterpart).

package com.tekthar.graphiti.testsupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Assumptions;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * The test database: the JDBC URL in {@code GRAPHITI_TEST_POSTGRES}, for example
 * {@code jdbc:postgresql://localhost:5432/graphiti_pg_tests?user=postgres}. When it is unset or unreachable, the
 * PostgreSQL tests are skipped, never failed. Each test uses its own schema and drops it.
 */
public final class TestPostgres {
    /** The JDBC URL, or {@code null}. */
    public static final String URL = System.getenv("GRAPHITI_TEST_POSTGRES");

    private static final String SKIP_REASON = probe();

    private TestPostgres() {
    }

    /** Why the database cannot be used, or {@code null} when it can. */
    public static String skipReason() {
        return SKIP_REASON;
    }

    /** Skips the calling test (JUnit assumption) when the database cannot be used. */
    public static void skipIfUnavailable() {
        Assumptions.assumeTrue(SKIP_REASON == null, SKIP_REASON);
    }

    public static DataSource dataSource() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(URL);
        return dataSource;
    }

    /** A unique schema name. */
    public static String newSchema(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    public static void dropSchema(String schema) {
        execute("DROP SCHEMA IF EXISTS \"" + schema + "\" CASCADE");
    }

    public static void execute(String sql) {
        try (Connection connection = dataSource().getConnection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static long count(String schema, String table) {
        return ((Number) column("SELECT count(*) FROM \"" + schema + "\".\"" + table + "\"").get(0)).longValue();
    }

    /** The first column of every row, as strings. */
    public static List<String> strings(String sql, Object... params) {
        List<String> result = new ArrayList<>();
        for (Object value : column(sql, params)) {
            result.add(value == null ? null : value.toString());
        }
        return result;
    }

    /** The first column of every row. */
    public static List<Object> column(String sql, Object... params) {
        try (Connection connection = dataSource().getConnection();
                PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                statement.setObject(i + 1, params[i]);
            }
            List<Object> result = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.add(rows.getObject(1));
                }
            }
            return result;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("try") // The connection is opened only to check it can be.
    private static String probe() {
        if (URL == null || URL.isEmpty()) {
            return "GRAPHITI_TEST_POSTGRES is not set (a JDBC URL such as "
                    + "jdbc:postgresql://localhost:5432/graphiti_pg_tests?user=postgres).";
        }
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(URL);
        dataSource.setConnectTimeout(5);
        try (Connection connection = dataSource.getConnection()) {
            return null;
        } catch (SQLException e) {
            return "PostgreSQL is not reachable at " + URL + ": " + e.getMessage();
        }
    }
}
