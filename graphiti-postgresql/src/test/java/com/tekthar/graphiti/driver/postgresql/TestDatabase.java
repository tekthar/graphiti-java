// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/TestDatabase.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * The test database: the JDBC URL in {@code GRAPHITI_TEST_POSTGRES}, for example
 * {@code jdbc:postgresql://localhost:5432/graphiti_pg_tests?user=postgres}. When it is unset or unreachable, the
 * PostgreSQL tests are skipped, never failed.
 */
final class TestDatabase {
    static final String URL = System.getenv("GRAPHITI_TEST_POSTGRES");

    private static final String SKIP_REASON = probe();

    private TestDatabase() {
    }

    /** Why the database cannot be used, or {@code null} when it can. */
    static String skipReason() {
        return SKIP_REASON;
    }

    static DataSource dataSource() {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(URL);
        return dataSource;
    }

    /** A unique schema name for one test or test class. */
    static String newSchema() {
        return "t_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    static void dropSchema(String schema) {
        execute("DROP SCHEMA IF EXISTS \"" + schema + "\" CASCADE");
    }

    static void execute(String sql) {
        try (Connection connection = dataSource().getConnection(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    static long count(String schema, String table) {
        return scalarLong("SELECT count(*) FROM \"" + schema + "\".\"" + table + "\"");
    }

    static long scalarLong(String sql, Object... params) {
        List<Object> values = column(sql, params);
        return ((Number) values.get(0)).longValue();
    }

    /** The first column of every row. */
    static List<Object> column(String sql, Object... params) {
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
