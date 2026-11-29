// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search.py (_trace_phase) and graphiti_core/tracer.py (Graphiti v0.31.2), by way of
// graphiti-net.

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.telemetry.GraphitiTelemetry;
import com.tekthar.graphiti.telemetry.Span;

/**
 * Search tracing through {@link GraphitiTelemetry}, on the source {@link #SOURCE_NAME}. Span names and attributes
 * match upstream's ({@code search.edge_search}, {@code search.edge_search.rerank} and so on).
 */
public final class SearchTracing {
    /** The source name of search spans: {@link GraphitiTelemetry#SEARCH_SOURCE_NAME}. */
    public static final String SOURCE_NAME = GraphitiTelemetry.SEARCH_SOURCE_NAME;

    private SearchTracing() {
    }

    /**
     * Starts a phase span with attributes, given as alternating keys and values. Close it to end the span; call
     * {@link Phase#ok()} on success or {@link Phase#fail} on error, as upstream's {@code _trace_phase}.
     */
    static Phase start(String name, Object... attributes) {
        Phase phase = new Phase(GraphitiTelemetry.startSpan(SOURCE_NAME, name));
        phase.add(attributes);
        return phase;
    }

    /** Runs {@code body} inside a span, marking it ok or recording the error. */
    static <T> T trace(String name, Object[] attributes, PhaseBody<T> body) {
        try (Phase phase = start(name, attributes)) {
            try {
                T result = body.run(phase);
                phase.ok();
                return result;
            } catch (RuntimeException | Error e) {
                phase.fail(e);
                throw e;
            }
        }
    }

    /** Alternating attribute keys and values. */
    static Object[] attrs(Object... keysAndValues) {
        return keysAndValues;
    }

    /** The body of a traced phase. */
    @FunctionalInterface
    interface PhaseBody<T> {
        T run(Phase phase);
    }

    /** A traced phase; a no-op when nobody listens. */
    static final class Phase implements AutoCloseable {
        private final Span span;

        Phase(Span span) {
            this.span = span;
        }

        /** Sets attributes given as alternating keys and values; {@code null} values are skipped. */
        Phase add(Object... attributes) {
            if (!span.isRecording()) {
                return this;
            }
            for (int i = 0; i + 1 < attributes.length; i += 2) {
                Object value = attributes[i + 1];
                if (value != null) {
                    span.setAttribute((String) attributes[i], value);
                }
            }
            return this;
        }

        void ok() {
            span.setOk();
        }

        void fail(Throwable exception) {
            GraphitiTelemetry.recordError(span, exception);
        }

        @Override
        public void close() {
            span.close();
        }
    }
}
