// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition, standing in for the HttpRequestException the OpenAI .NET SDK lets through (and the OpenAI
// Python SDK's APIConnectionError).

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.GraphitiException;

/** A provider API could not be reached, or the connection failed or timed out before a response arrived. */
public class ApiConnectionException extends GraphitiException {
    public ApiConnectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
