// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: JDBC plumbing for the PostgreSQL driver (graphiti-net uses Npgsql directly).

package com.tekthar.graphiti.driver.postgresql;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/** Small JDBC helpers: run statements, map rows, read arrays and timestamps. */
final class Jdbc {
    private Jdbc() {
    }

    /** Maps the current row. */
    interface RowMapper<T> {
        T map(ResultSet row) throws SQLException;
    }

    /** Work on an open connection. */
    interface Work<R> {
        R run(Connection connection) throws SQLException;
    }

    static <T> List<T> query(Connection connection, SqlBuilder sql, RowMapper<T> mapper) throws SQLException {
        try (PreparedStatement statement = sql.prepare(connection); ResultSet rows = statement.executeQuery()) {
            List<T> result = new ArrayList<>();
            while (rows.next()) {
                result.add(mapper.map(rows));
            }
            return result;
        }
    }

    static <T> List<T> query(Connection connection, String sql, RowMapper<T> mapper, Param... params)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(connection, statement, params);
            try (ResultSet rows = statement.executeQuery()) {
                List<T> result = new ArrayList<>();
                while (rows.next()) {
                    result.add(mapper.map(rows));
                }
                return result;
            }
        }
    }

    static int update(Connection connection, SqlBuilder sql) throws SQLException {
        try (PreparedStatement statement = sql.prepare(connection)) {
            return statement.executeUpdate();
        }
    }

    static int update(Connection connection, String sql, Param... params) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(connection, statement, params);
            return statement.executeUpdate();
        }
    }

    /** Runs SQL without parameters (DDL, scripts). */
    static void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    static void bind(Connection connection, PreparedStatement statement, Param... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            params[i].bind(connection, statement, i + 1);
        }
    }

    static void bind(Connection connection, PreparedStatement statement, List<Param> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            params.get(i).bind(connection, statement, i + 1);
        }
    }

    /** A {@code text[]} column as a list ({@code null} as empty). */
    static List<String> strings(ResultSet row, int column) throws SQLException {
        Array array = row.getArray(column);
        if (array == null) {
            return new ArrayList<>();
        }
        try {
            Object[] values = (Object[]) array.getArray();
            List<String> result = new ArrayList<>(values.length);
            for (Object v : values) {
                result.add((String) v);
            }
            return result;
        } finally {
            array.free();
        }
    }

    /** A {@code real[]} column as a vector, or {@code null}. */
    static float[] floats(ResultSet row, int column) throws SQLException {
        Array array = row.getArray(column);
        if (array == null) {
            return null;
        }
        try {
            Object[] values = (Object[]) array.getArray();
            float[] result = new float[values.length];
            for (int i = 0; i < values.length; i++) {
                result[i] = ((Number) values[i]).floatValue();
            }
            return result;
        } finally {
            array.free();
        }
    }

    /** A {@code timestamptz} column in UTC, or {@code null}. */
    static OffsetDateTime time(ResultSet row, int column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
