// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: the unchecked counterpart of the System.Text.Json JsonException graphiti-net throws (and
// retries) when an LLM answer is not valid JSON or does not match the response model.

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.GraphitiException;

/**
 * An LLM answer was not valid JSON, or did not match the response model (a required field missing, a field of the
 * wrong type, a {@code null} where none is allowed). {@link LLMClient} retries it, as upstream retries
 * {@code json.JSONDecodeError} and Pydantic validation errors.
 */
public final class JsonResponseException extends GraphitiException {
    public JsonResponseException(String message) {
        super(message);
    }

    public JsonResponseException(String message, Throwable cause) {
        super(message, cause);
    }
}
