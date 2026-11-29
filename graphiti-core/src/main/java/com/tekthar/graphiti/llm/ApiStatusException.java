// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition, standing in for the ClientResultException the OpenAI .NET SDK throws (and the OpenAI
// Python SDK's APIStatusError).

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.GraphitiException;

/**
 * A provider API answered with an HTTP error status. Status 429 is translated to {@link RateLimitException} by the
 * clients; 5xx statuses are retryable (see {@link LLMClient#isServerOrRetryError}).
 */
public class ApiStatusException extends GraphitiException {
    private final int statusCode;
    private final String responseBody;

    /**
     * Creates the exception.
     *
     * @param statusCode the HTTP status, or 0 when there was no response
     * @param message the message
     * @param responseBody the response body, or {@code null}
     */
    public ApiStatusException(int statusCode, String message, String responseBody) {
        super(message);
        this.statusCode = statusCode;
        this.responseBody = responseBody;
    }

    /** The HTTP status, or 0 when there was no response. */
    public int getStatusCode() {
        return statusCode;
    }

    /** The response body, or {@code null}. */
    public String getResponseBody() {
        return responseBody;
    }
}
