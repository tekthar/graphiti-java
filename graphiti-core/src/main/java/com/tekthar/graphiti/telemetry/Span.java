// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Telemetry/GraphitiTelemetry.cs (System.Diagnostics.Activity).

package com.tekthar.graphiti.telemetry;

/** One traced operation, as .NET's {@code Activity}. Close it when the operation ends. */
public interface Span extends AutoCloseable {
    /** A span that records nothing. */
    Span NOOP = new Span() {
        @Override
        public boolean isRecording() {
            return false;
        }

        @Override
        public Span setAttribute(String key, Object value) {
            return this;
        }

        @Override
        public void setOk() {
        }

        @Override
        public void setError(String description) {
        }

        @Override
        public void close() {
        }
    };

    /** Whether anything listens; skip expensive attributes when it is {@code false}. */
    boolean isRecording();

    /** Sets an attribute (a tag). Values are strings, numbers or booleans. */
    Span setAttribute(String key, Object value);

    /** Marks the span successful. */
    void setOk();

    /** Marks the span failed. */
    void setError(String description);

    /** Ends the span. */
    @Override
    void close();
}
