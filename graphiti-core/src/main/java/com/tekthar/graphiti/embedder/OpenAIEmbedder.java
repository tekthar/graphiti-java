// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/embedder/openai.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.embedder;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.llm.OpenAIApi;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Embeds text with OpenAI's embeddings API. Embeddings are cut to {@link EmbedderConfig#getEmbeddingDim()}
 * dimensions; no {@code dimensions} parameter is sent, as upstream. Works with Azure OpenAI too when given an
 * {@link OpenAIApi} built for Azure.
 */
public class OpenAIEmbedder extends EmbedderClient {
    private final OpenAIEmbedderConfig config;
    private final OpenAIApi client;

    /** An embedder with default settings; the API key comes from {@code OPENAI_API_KEY}. */
    public OpenAIEmbedder() {
        this(null, null);
    }

    /** An embedder from settings. */
    public OpenAIEmbedder(OpenAIEmbedderConfig config) {
        this(config, null);
    }

    /**
     * Creates the embedder.
     *
     * @param config the settings; {@code null} means defaults
     * @param client an API client to use instead of creating one from {@code config}; may be {@code null}
     */
    public OpenAIEmbedder(OpenAIEmbedderConfig config, OpenAIApi client) {
        this.config = config != null ? config : new OpenAIEmbedderConfig();
        this.client = client != null ? client : OpenAIApi.create(this.config.getApiKey(), this.config.getBaseUrl());
    }

    /** The settings. */
    public OpenAIEmbedderConfig getConfig() {
        return config;
    }

    /** The API client the requests go through. */
    public OpenAIApi getClient() {
        return client;
    }

    @Override
    public float[] create(String inputData, CancellationToken cancellationToken) {
        Objects.requireNonNull(inputData, "inputData");
        JsonNode response = client.embeddings(config.getEmbeddingModel(),
                EmbeddingWire.request(config.getEmbeddingModel(), inputData), cancellationToken);
        return truncate(EmbeddingWire.embeddings(response).get(0));
    }

    @Override
    public List<float[]> createBatch(List<String> inputDataList, CancellationToken cancellationToken) {
        Objects.requireNonNull(inputDataList, "inputDataList");
        JsonNode response = client.embeddings(config.getEmbeddingModel(),
                EmbeddingWire.request(config.getEmbeddingModel(), inputDataList), cancellationToken);
        List<float[]> result = new ArrayList<>();
        for (float[] embedding : EmbeddingWire.embeddings(response)) {
            result.add(truncate(embedding));
        }
        return result;
    }

    private float[] truncate(float[] embedding) {
        return embedding.length > config.getEmbeddingDim()
                ? Arrays.copyOf(embedding, config.getEmbeddingDim())
                : embedding;
    }
}
