// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: the driver conformance suite against Active Objects (no upstream or graphiti-net
// counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.conformance.DriverConformanceSuite;

/**
 * The conformance suite against {@link ActiveObjectsGraphDriver} over real Active Objects and H2, a fresh database
 * per test (so the whole-graph tests run too). The search cache keeps snapshots until the driver writes, so the
 * suite also checks that every write invalidates it.
 */
class ActiveObjectsDriverConformanceTest extends DriverConformanceSuite {
    private AoTestDatabase database;

    @Override
    protected GraphDriver createDriver() {
        database = AoTestDatabase.create();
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
