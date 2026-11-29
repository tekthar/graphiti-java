// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's ModelCallGate.cs (a graphiti-net addition).

package com.tekthar.graphiti;

/**
 * Asked before each LLM, embedding and rerank call a {@link Graphiti} operation makes; it can refuse the call, for
 * example when a budget is spent. A refusal throws {@link ModelCallRefusedException} out of the operation.
 *
 * <p>LLM calls are checked in {@code LLMClient.generateResponse}, after a cache miss and before the provider is called.
 * Embedding and rerank calls are checked by wrappers {@link Graphiti} puts around its embedder and cross-encoder when a
 * gate is configured.
 */
@FunctionalInterface
public interface ModelCallGate {
    /**
     * Whether the call may run.
     *
     * @param modelCall the call about to be made
     * @param cancellationToken cancels the check
     * @return {@code true} to allow the call; {@code false} to refuse it
     */
    boolean allow(ModelCallInfo modelCall, CancellationToken cancellationToken);
}
