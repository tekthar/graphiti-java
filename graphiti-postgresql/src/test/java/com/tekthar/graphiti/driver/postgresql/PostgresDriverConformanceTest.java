// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/PostgresConformanceTests.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.conformance.DriverConformanceSuite;
import org.junit.jupiter.api.AfterAll;

/**
 * The shared driver conformance suite against one PostgreSQL schema shared by every test, at the default embedding
 * size (1024), with exact vector search, as a production database would be used.
 */
class PostgresDriverConformanceTest extends DriverConformanceSuite {
    private static final String SCHEMA = TestDatabase.newSchema();
    private static PostgresDriver shared;

    @Override
    protected String skipReason() {
        return TestDatabase.skipReason();
    }

    @Override
    protected boolean isIsolated() {
        return false;
    }

    @Override
    protected int embeddingDimension() {
        return PostgresGraphOptions.DEFAULT_EMBEDDING_DIMENSION;
    }

    @Override
    protected GraphDriver createDriver() {
        synchronized (PostgresDriverConformanceTest.class) {
            if (shared == null) {
                shared = new PostgresDriver(TestDatabase.dataSource(),
                        PostgresGraphOptions.builder().schema(SCHEMA).build());
                shared.graphOps().buildIndicesAndConstraints(true);
            }
            return shared;
        }
    }

    @Override
    protected void closeDriver(GraphDriver driver) {
        // Shared by every test.
    }

    @AfterAll
    static void dropSchema() {
        if (shared != null) {
            TestDatabase.dropSchema(SCHEMA);
        }
    }
}
