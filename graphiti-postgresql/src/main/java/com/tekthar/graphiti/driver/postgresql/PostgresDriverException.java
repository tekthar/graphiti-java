// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition (graphiti-net lets Npgsql's PostgresException through).

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.GraphitiException;
import java.sql.SQLException;

/**
 * A database call of {@link PostgresDriver} failed. The cause is the JDBC driver's {@link SQLException}; its
 * {@link #getSqlState()} is the PostgreSQL error code.
 */
public class PostgresDriverException extends GraphitiException {
    private static final long serialVersionUID = 1L;

    public PostgresDriverException(String message, SQLException cause) {
        super(message + ": " + cause.getMessage(), cause);
    }

    /** The SQLSTATE of the failed call, or {@code null}. */
    public String getSqlState() {
        return getCause() instanceof SQLException ? ((SQLException) getCause()).getSQLState() : null;
    }
}
