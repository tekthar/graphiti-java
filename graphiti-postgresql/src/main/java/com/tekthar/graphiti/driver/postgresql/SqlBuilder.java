// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/Internal/SqlBuilder.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Builds a SQL statement with parameters. Every value goes through a parameter; only identifiers the driver controls
 * are written into the text.
 *
 * <p>Like graphiti-net's numbered {@code $1} placeholders, a placeholder returned by {@link #param} may be used any
 * number of times and in any order: placeholders are markers until {@link #prepare}, which turns each occurrence into
 * a JDBC {@code ?} and binds its value, in text order.
 */
final class SqlBuilder {
    private static final char START = '\u0001';
    private static final char END = '\u0002';

    private final StringBuilder sql = new StringBuilder();
    private final List<Param> params = new ArrayList<>();

    SqlBuilder append(String text) {
        sql.append(text);
        return this;
    }

    /** Adds a parameter and returns its placeholder. */
    String param(Param value) {
        params.add(value);
        return START + Integer.toString(params.size() - 1) + END;
    }

    String text(String value) {
        return param(Param.text(value));
    }

    String textArray(Collection<String> values) {
        return param(Param.textArray(values));
    }

    String intValue(int value) {
        return param(Param.intValue(value));
    }

    String doubleValue(double value) {
        return param(Param.doubleValue(value));
    }

    String time(OffsetDateTime value) {
        return param(Param.time(value));
    }

    String jsonb(String json) {
        return "CAST(" + param(Param.text(json)) + " AS jsonb)";
    }

    String vector(float[] value) {
        return "CAST(" + param(Param.vector(value)) + " AS vector)";
    }

    boolean isEmpty() {
        return sql.length() == 0;
    }

    @Override
    public String toString() {
        return sql.toString();
    }

    /** Prepares the statement and binds every placeholder occurrence. */
    PreparedStatement prepare(Connection connection) throws SQLException {
        StringBuilder text = new StringBuilder(sql.length());
        List<Param> bound = new ArrayList<>();
        int i = 0;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c != START) {
                text.append(c);
                i++;
                continue;
            }
            int end = sql.indexOf(String.valueOf(END), i);
            bound.add(params.get(Integer.parseInt(sql.substring(i + 1, end))));
            text.append('?');
            i = end + 1;
        }

        PreparedStatement statement = connection.prepareStatement(text.toString());
        try {
            for (int p = 0; p < bound.size(); p++) {
                bound.get(p).bind(connection, statement, p + 1);
            }
            return statement;
        } catch (SQLException | RuntimeException e) {
            statement.close();
            throw e;
        }
    }
}
