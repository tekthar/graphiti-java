// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: the driver conformance suite against Active Objects on PostgreSQL (no upstream or
// graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.conformance.DriverConformanceSuite;

/**
 * The conformance suite against {@link ActiveObjectsGraphDriver} over real Active Objects on PostgreSQL, a fresh
 * schema per test. PostgreSQL folds unquoted identifiers to lower case while Active Objects creates upper-case quoted
 * ones, so this run checks that every query the driver sends is quoted correctly by Active Objects (H2 accepts
 * unquoted upper-case names either way).
 *
 * <p>Skipped unless {@code GRAPHITI_AO_TEST_POSTGRES_URL} (a JDBC URL, with {@code GRAPHITI_AO_TEST_POSTGRES_USER}
 * and {@code GRAPHITI_AO_TEST_POSTGRES_PASSWORD}) is set, as an environment variable or system property.
 */
class ActiveObjectsPostgresConformanceTest extends DriverConformanceSuite {
    private AoTestDatabase database;

    static String setting(String name, String fallback) {
        String value = System.getProperty(name);
        if (value == null || value.isEmpty()) {
            value = System.getenv(name);
        }
        return value == null || value.isEmpty() ? fallback : value;
    }

    @Override
    protected String skipReason() {
        return setting("GRAPHITI_AO_TEST_POSTGRES_URL", null) == null
                ? "GRAPHITI_AO_TEST_POSTGRES_URL is not set" : null;
    }

    @Override
    protected GraphDriver createDriver() {
        database = AoTestDatabase.createPostgres(setting("GRAPHITI_AO_TEST_POSTGRES_URL", null),
                setting("GRAPHITI_AO_TEST_POSTGRES_USER", "postgres"),
                setting("GRAPHITI_AO_TEST_POSTGRES_PASSWORD", ""));
        return new ActiveObjectsGraphDriver(database.activeObjects(), null);
    }

    @Override
    protected void closeDriver(GraphDriver driver) throws Exception {
        try {
            driver.close();
        } finally {
            database.close();
        }
    }

    @Override
    protected int embeddingDimension() {
        return 8;
    }
}
