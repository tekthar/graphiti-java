// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/Conformance/GraphDriverConformanceTests*.cs (no upstream
// counterpart).

package com.tekthar.graphiti.driver.conformance;

/**
 * The driver conformance suite: every {@link com.tekthar.graphiti.driver.GraphDriver} member and every rule in the
 * contract docs. A driver passes by extending this class in its own test module (graphiti-core's test-jar) and
 * implementing {@link #createDriver()}:
 *
 * <pre>{@code
 * class PostgresDriverConformanceTest extends DriverConformanceSuite {
 *     protected GraphDriver createDriver() {
 *         GraphDriver driver = new PostgresGraphDriver(TestDatabase.dataSource());
 *         driver.graphOps().buildIndicesAndConstraints(false);
 *         return driver;
 *     }
 *
 *     // One database shared by every test: skip the whole-graph checks.
 *     protected boolean isIsolated() { return false; }
 *
 *     // The vector column's size; test vectors are padded with zeros.
 *     protected int embeddingDimension() { return 1024; }
 * }
 * }</pre>
 *
 * <p>The tests are split by area into a chain of abstract classes ({@link RecordConformance},
 * {@link LookupConformance}, {@link EpisodeConformance}, {@link SearchConformance}, {@link FilterConformance},
 * {@link MaintenanceConformance}); this class is the end of the chain and holds them all. The hooks are in
 * {@link DriverConformanceSupport}: {@link #createDriver()} (required), {@link #closeDriver}, {@link #isIsolated()},
 * {@link #embeddingDimension()} and {@link #skipReason()}.
 */
public abstract class DriverConformanceSuite extends MaintenanceConformance {
}
