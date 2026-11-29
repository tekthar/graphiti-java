// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/embedder/azure_openai.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.embedder;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.llm.OpenAIApi;
import com.tekthar.graphiti.llm.ProviderLog;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Embeds text with Azure OpenAI. Pass an {@link OpenAIApi} built with {@link OpenAIApi.Builder#azure} or
 * {@link OpenAIApi.Builder#azureV1}. Unlike {@link OpenAIEmbedder}, embeddings are returned at full length, as
 * upstream.
 */
public class AzureOpenAIEmbedderClient extends EmbedderClient {
    /** The default embedding deployment name. */
    public static final String DEFAULT_MODEL = "text-embedding-3-small";

    private final OpenAIApi azureClient;
    private final String model;
    private volatile Logger logger = LoggerFactory.getLogger(AzureOpenAIEmbedderClient.class);

    /** An embedder for the {@link #DEFAULT_MODEL} deployment. */
    public AzureOpenAIEmbedderClient(OpenAIApi azureClient) {
        this(azureClient, DEFAULT_MODEL);
    }

    /**
     * Creates the embedder.
     *
     * @param azureClient the API client for the Azure resource
     * @param model the embedding deployment name
     */
    public AzureOpenAIEmbedderClient(OpenAIApi azureClient, String model) {
        this.azureClient = Objects.requireNonNull(azureClient, "azureClient");
        this.model = Objects.requireNonNull(model, "model");
    }

    /** The API client the requests go through. */
    public OpenAIApi getAzureClient() {
        return azureClient;
    }

    /** The embedding deployment name. */
    public String getModel() {
        return model;
    }

    /** Where errors are logged. */
    public void setLogger(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    @Override
    public float[] create(String inputData, CancellationToken cancellationToken) {
        return createBatch(List.of(inputData), cancellationToken).get(0);
    }

    @Override
    public List<float[]> createBatch(List<String> inputDataList, CancellationToken cancellationToken) {
        Objects.requireNonNull(inputDataList, "inputDataList");
        try {
            JsonNode response = azureClient.embeddings(model, EmbeddingWire.request(model, inputDataList),
                    cancellationToken);
            return EmbeddingWire.embeddings(response);
        } catch (CancellationException e) {
            throw e;
        } catch (RuntimeException e) {
            ProviderLog.embeddingError(logger, e, "Azure OpenAI");
            throw e;
        }
    }
}
