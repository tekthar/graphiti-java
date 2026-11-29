// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

/** A search reranker was misconfigured or failed. */
public final class SearchRerankerException extends GraphitiException {
    public SearchRerankerException(String message) {
        super(message);
    }
}
