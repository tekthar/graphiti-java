// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/InMemory/InMemoryDriverConformanceTests.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.inmemory;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.conformance.DriverConformanceSuite;

/** The conformance suite against a fresh in-memory driver per test. */
class InMemoryDriverConformanceTest extends DriverConformanceSuite {
    @Override
    protected GraphDriver createDriver() {
        return new InMemoryGraphDriver();
    }
}
