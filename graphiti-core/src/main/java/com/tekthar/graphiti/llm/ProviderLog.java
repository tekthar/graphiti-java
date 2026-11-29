// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Llm/ProviderLog.cs (a graphiti-net addition).

package com.tekthar.graphiti.llm;

import org.slf4j.Logger;

/** Log messages of the LLM, embedder and cross-encoder clients. Texts follow upstream's log lines. */
public final class ProviderLog {
    private ProviderLog() {
    }

    public static void cacheHit(Logger logger, String cacheKey) {
        logger.debug("Cache hit for {}", cacheKey);
    }

    public static void corruptedCacheEntry(Logger logger, String cacheKey) {
        logger.warn("Corrupted cache entry for key {}, ignoring", cacheKey);
    }

    public static void retrying(Logger logger, Throwable exception, String method, int attempt) {
        logger.warn("Retrying {} after {} attempts...", method, attempt, exception);
    }

    public static void authenticationError(Logger logger, Throwable exception) {
        logger.error("OpenAI Authentication Error. Please verify your API key is correct.", exception);
    }

    public static void connectionError(Logger logger, Throwable exception) {
        logger.error("Connection error communicating with OpenAI API. Please check your network connection and API "
                + "key.", exception);
    }

    public static void generationError(Logger logger, Throwable exception) {
        logger.error("Error in generating LLM response", exception);
    }

    public static void maxRetriesExceeded(Logger logger, Throwable exception, int maxRetries) {
        logger.error("Max retries ({}) exceeded.", maxRetries, exception);
    }

    public static void retryingAfterApplicationError(Logger logger, Throwable exception, int attempt, int maxRetries) {
        logger.warn("Retrying after application error (attempt {}/{})", attempt, maxRetries, exception);
    }

    public static void embeddingError(Logger logger, Throwable exception, String provider) {
        logger.error("Error in {} embedding", provider, exception);
    }

    public static void unparsableScore(Logger logger, String scoreText) {
        logger.warn("Could not extract numeric score from response: {}", scoreText);
    }

    public static void emptyScore(Logger logger) {
        logger.warn("Empty response from the LLM for passage scoring");
    }
}
