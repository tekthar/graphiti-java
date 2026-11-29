// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/llm_client/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.GraphitiException;

/** The provider's rate limit was exceeded. Upstream: {@code RateLimitError}. */
public final class RateLimitException extends GraphitiException {
    /** The default message. */
    public static final String DEFAULT_MESSAGE = "Rate limit exceeded. Please try again later.";

    /** Creates the exception with the default message. */
    public RateLimitException() {
        super(DEFAULT_MESSAGE);
    }

    /** Creates the exception with a message. */
    public RateLimitException(String message) {
        super(message);
    }

    /** Creates the exception with a message and the provider's exception. */
    public RateLimitException(String message, Throwable cause) {
        super(message, cause);
    }
}
