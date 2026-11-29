// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.PostgreSql.Tests/PostgresConformanceTests.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.conformance.DriverConformanceSuite;

/**
 * The conformance suite with a fresh schema per test (so whole-graph tests run too), with a table prefix,
 * approximate HNSW vector search and a small vector column.
 */
class PostgresIsolatedConformanceTest extends DriverConformanceSuite {
    private String schema;

    @Override
    protected String skipReason() {
        return TestDatabase.skipReason();
    }

    @Override
    protected int embeddingDimension() {
        return 4;
    }

    @Override
    protected GraphDriver createDriver() {
        schema = TestDatabase.newSchema();
        PostgresDriver driver = new PostgresDriver(TestDatabase.dataSource(), PostgresGraphOptions.builder()
                .schema(schema).tablePrefix("graph_").embeddingDimension(4).approximateVectorSearch(true).build());
        driver.graphOps().buildIndicesAndConstraints(false);
        return driver;
    }

    @Override
    protected void closeDriver(GraphDriver driver) {
        driver.close();
        if (schema != null) {
            TestDatabase.dropSchema(schema);
        }
    }
}
