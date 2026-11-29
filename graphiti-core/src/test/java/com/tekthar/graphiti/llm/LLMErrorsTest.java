// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/llm_client/test_errors.py (Graphiti v0.31.2), by way of graphiti-net. Upstream's "message is
// required" tests are compile-time checks in Java: RefusalException and EmptyResponseException have no no-argument
// constructor.

package com.tekthar.graphiti.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.GraphitiException;
import org.junit.jupiter.api.Test;

class LLMErrorsTest {
    @Test
    void rateLimitDefaultMessage() {
        RateLimitException error = new RateLimitException();
        assertEquals("Rate limit exceeded. Please try again later.", error.getMessage());
        assertTrue(error instanceof GraphitiException);
    }

    @Test
    void rateLimitCustomMessage() {
        assertEquals("Custom rate limit message", new RateLimitException("Custom rate limit message").getMessage());
    }

    @Test
    void refusalMessageAssignment() {
        String message = "The LLM refused to respond to this prompt.";
        assertEquals(message, new RefusalException(message).getMessage());
    }

    @Test
    void emptyResponseMessageAssignment() {
        String message = "The LLM returned an empty response.";
        assertEquals(message, new EmptyResponseException(message).getMessage());
    }

    @Test
    void errorsHaveNoNoArgumentConstructor() {
        assertThrows(NoSuchMethodException.class, () -> RefusalException.class.getConstructor());
        assertThrows(NoSuchMethodException.class, () -> EmptyResponseException.class.getConstructor());
    }
}
