// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/Internal/SqlBuilder.cs (Params; no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;

/**
 * A typed JDBC parameter value. Every value the driver sends goes through one of these; only identifiers the driver
 * controls are written into SQL text. Arrays are created with {@link Connection#createArrayOf}, timestamps are sent
 * as UTC {@link OffsetDateTime}s (JDBC 4.2), and JSON, vectors and text search configurations are sent as text and
 * cast in SQL ({@code CAST(? AS jsonb)}, {@code CAST(? AS vector)}), so no PostgreSQL-specific JDBC type is needed.
 */
final class Param {
    private enum Kind {
        TEXT, TEXT_ARRAY, INT, INT_ARRAY, DOUBLE, TIME
    }

    private final Kind kind;
    private final Object value;

    private Param(Kind kind, Object value) {
        this.kind = kind;
        this.value = value;
    }

    static Param text(String value) {
        return new Param(Kind.TEXT, value);
    }

    static Param textArray(Collection<String> values) {
        return new Param(Kind.TEXT_ARRAY, values == null ? null : values.toArray(new String[0]));
    }

    static Param intValue(int value) {
        return new Param(Kind.INT, value);
    }

    static Param intArray(int[] values) {
        Integer[] boxed = new Integer[values.length];
        for (int i = 0; i < values.length; i++) {
            boxed[i] = values[i];
        }
        return new Param(Kind.INT_ARRAY, boxed);
    }

    static Param doubleValue(double value) {
        return new Param(Kind.DOUBLE, value);
    }

    static Param time(OffsetDateTime value) {
        return new Param(Kind.TIME, value == null ? null : value.withOffsetSameInstant(ZoneOffset.UTC));
    }

    /** A vector as pgvector's text form, {@code [1.0,2.5,...]}; cast with {@code CAST(? AS vector)}. */
    static Param vector(float[] value) {
        return new Param(Kind.TEXT, value == null ? null : vectorLiteral(value));
    }

    static String vectorLiteral(float[] value) {
        StringBuilder sb = new StringBuilder(value.length * 8 + 2).append('[');
        for (int i = 0; i < value.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            // Float.toString is the shortest decimal that reads back as the same float, as pgvector's parser does.
            sb.append(Float.toString(value[i]));
        }
        return sb.append(']').toString();
    }

    void bind(Connection connection, PreparedStatement statement, int index) throws SQLException {
        switch (kind) {
            case TEXT:
                if (value == null) {
                    statement.setNull(index, Types.VARCHAR);
                } else {
                    statement.setString(index, (String) value);
                }
                break;
            case TEXT_ARRAY:
                bindArray(connection, statement, index, "text", (Object[]) value);
                break;
            case INT_ARRAY:
                bindArray(connection, statement, index, "int4", (Object[]) value);
                break;
            case INT:
                statement.setInt(index, (Integer) value);
                break;
            case DOUBLE:
                statement.setDouble(index, (Double) value);
                break;
            case TIME:
                if (value == null) {
                    statement.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
                } else {
                    statement.setObject(index, value, Types.TIMESTAMP_WITH_TIMEZONE);
                }
                break;
            default:
                throw new IllegalStateException(kind.toString());
        }
    }

    private static void bindArray(Connection connection, PreparedStatement statement, int index, String type,
            Object[] values) throws SQLException {
        if (values == null) {
            statement.setNull(index, Types.ARRAY);
            return;
        }
        Array array = connection.createArrayOf(type, values);
        statement.setArray(index, array);
    }
}
