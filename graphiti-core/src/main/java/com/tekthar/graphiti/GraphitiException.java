// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

/** Base exception for graphiti-java. Unchecked, as Python's and .NET's exceptions are. */
public class GraphitiException extends RuntimeException {
    public GraphitiException(String message) {
        super(message);
    }

    public GraphitiException(String message, Throwable cause) {
        super(message, cause);
    }
}
