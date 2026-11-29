// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.GraphitiException;

/** The LLM returned an empty response. Upstream: {@code EmptyResponseError}. */
public final class EmptyResponseException extends GraphitiException {
    /** Creates the exception with a message. */
    public EmptyResponseException(String message) {
        super(message);
    }

    /** Creates the exception with a message and an inner exception. */
    public EmptyResponseException(String message, Throwable cause) {
        super(message, cause);
    }
}
