// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Telemetry/GraphitiTelemetry.cs (System.Diagnostics.ActivitySource).

package com.tekthar.graphiti.telemetry;

/**
 * Starts spans. graphiti-java has no tracing dependency: to collect spans, implement this (for example over
 * OpenTelemetry's {@code Tracer}) and install it with {@link GraphitiTelemetry#setTracer}.
 */
@FunctionalInterface
public interface Tracer {
    /**
     * Starts a span.
     *
     * @param sourceName the component: {@link GraphitiTelemetry#SOURCE_NAME} or {@code GraphitiNet.Search}'s Java
     *     equivalent {@link GraphitiTelemetry#SEARCH_SOURCE_NAME}
     * @param name the span name, such as {@code graphiti.add_episode} or {@code llm.generate}
     * @return the span; {@link Span#NOOP} when nothing listens
     */
    Span startSpan(String sourceName, String name);
}
