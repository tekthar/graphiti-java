// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Telemetry/GraphitiTelemetry.cs. Upstream takes a Tracer object.

package com.tekthar.graphiti.telemetry;

import java.util.Objects;

/**
 * Tracing for graphiti-java. Upstream takes a {@code Tracer} object and graphiti-net uses an {@code ActivitySource};
 * graphiti-java has one process-wide {@link Tracer}, which does nothing until a host installs one.
 */
public final class GraphitiTelemetry {
    /** The source name of the library's own spans ({@code graphiti.*}, {@code llm.generate}). */
    public static final String SOURCE_NAME = "Graphiti";

    /** The source name of search spans. */
    public static final String SEARCH_SOURCE_NAME = "Graphiti.Search";

    private static final Tracer NOOP = (sourceName, name) -> Span.NOOP;
    private static volatile Tracer tracer = NOOP;

    private GraphitiTelemetry() {
    }

    /** The installed tracer. */
    public static Tracer getTracer() {
        return tracer;
    }

    /** Installs a tracer; {@code null} restores the no-op one. */
    public static void setTracer(Tracer value) {
        tracer = value == null ? NOOP : value;
    }

    /** Starts a span on the library's source. Never returns {@code null}. */
    public static Span startSpan(String name) {
        return startSpan(SOURCE_NAME, name);
    }

    /** Starts a span on the given source. Never returns {@code null}. */
    public static Span startSpan(String sourceName, String name) {
        Span span = tracer.startSpan(sourceName, Objects.requireNonNull(name, "name"));
        return span == null ? Span.NOOP : span;
    }

    /** Marks a span failed with the exception's message, as graphiti-net's {@code RecordError}. */
    public static void recordError(Span span, Throwable exception) {
        if (span == null || !span.isRecording()) {
            return;
        }
        span.setAttribute("exception.type", exception.getClass().getName());
        span.setAttribute("exception.message", String.valueOf(exception.getMessage()));
        span.setError(String.valueOf(exception.getMessage()));
    }
}
