// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/embedder/test_openai.py and tests/embedder/embedder_fixtures.py (Graphiti v0.31.2), by way of
// graphiti-net. The mocked SDK client is replaced by a fake HTTP transport.

package com.tekthar.graphiti.embedder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallKind;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.llm.FakeHttpTransport;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

@SuppressWarnings("try") // Scopes are held, not referenced.
class OpenAIEmbedderTest {
    /** Embedding values with the given multiplier and dimension. */
    static float[] createEmbeddingValues(float multiplier, int dimension) {
        float[] values = new float[dimension];
        Arrays.fill(values, multiplier);
        return values;
    }

    static float[] createEmbeddingValues(float multiplier) {
        return createEmbeddingValues(multiplier, 1536);
    }

    static String embeddingsResponse(float[]... embeddings) {
        ObjectNode json = JsonNodeFactory.instance.objectNode();
        json.put("object", "list");
        ArrayNode data = json.putArray("data");
        for (int i = 0; i < embeddings.length; i++) {
            ObjectNode item = data.addObject();
            item.put("object", "embedding");
            item.put("index", i);
            ArrayNode values = item.putArray("embedding");
            for (float v : embeddings[i]) {
                values.add(v);
            }
        }
        json.put("model", "text-embedding-3-small");
        ObjectNode usage = json.putObject("usage");
        usage.put("prompt_tokens", 1);
        usage.put("total_tokens", 1);
        return json.toString();
    }

    @Test
    void createCallsApiCorrectly() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(embeddingsResponse(createEmbeddingValues(0.1f)));
        OpenAIEmbedder embedder = new OpenAIEmbedder(OpenAIEmbedderConfig.builder().apiKey("test_api_key").build(),
                transport.client());

        float[] result = embedder.create("Test input");

        assertEquals(1, transport.getRequests().size());
        FakeHttpTransport.Recorded request = transport.getRequests().get(0);
        assertTrue(request.getPath().endsWith("/embeddings"));
        assertEquals(OpenAIEmbedderConfig.DEFAULT_EMBEDDING_MODEL, request.getBody().get("model").textValue());
        assertEquals("Test input", request.getBody().get("input").textValue());
        assertFalse(request.getBody().has("dimensions"));
        assertArrayEquals(Arrays.copyOf(createEmbeddingValues(0.1f), embedder.getConfig().getEmbeddingDim()), result);
    }

    @Test
    void createBatchProcessesMultipleInputs() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(embeddingsResponse(
                createEmbeddingValues(0.1f), createEmbeddingValues(0.2f), createEmbeddingValues(0.3f)));
        OpenAIEmbedder embedder = new OpenAIEmbedder(OpenAIEmbedderConfig.builder().apiKey("test_api_key").build(),
                transport.client());
        List<String> inputBatch = List.of("Input 1", "Input 2", "Input 3");

        List<float[]> result = embedder.createBatch(inputBatch);

        assertEquals(1, transport.getRequests().size());
        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals(OpenAIEmbedderConfig.DEFAULT_EMBEDDING_MODEL, body.get("model").textValue());
        List<String> sent = new ArrayList<>();
        body.get("input").forEach(n -> sent.add(n.textValue()));
        assertEquals(inputBatch, sent);
        assertEquals(3, result.size());
        assertArrayEquals(Arrays.copyOf(createEmbeddingValues(0.1f), 1024), result.get(0));
        assertArrayEquals(Arrays.copyOf(createEmbeddingValues(0.2f), 1024), result.get(1));
        assertArrayEquals(Arrays.copyOf(createEmbeddingValues(0.3f), 1024), result.get(2));
    }

    @Test
    void shorterEmbeddingsAreNotPadded() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(embeddingsResponse(createEmbeddingValues(0.5f, 8)));
        OpenAIEmbedder embedder = new OpenAIEmbedder(
                OpenAIEmbedderConfig.builder().embeddingModel("custom").embeddingDim(16).build(), transport.client());

        float[] result = embedder.create("x");

        assertEquals(8, result.length);
        assertEquals("custom", transport.getRequests().get(0).getBody().get("model").textValue());
    }

    @Test
    void base64EmbeddingsAreDecoded() {
        ByteBuffer buffer = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putFloat(0.25f).putFloat(-1.5f);
        String response = "{\"data\": [{\"index\": 0, \"embedding\": \""
                + Base64.getEncoder().encodeToString(buffer.array()) + "\"}]}";
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(response);
        OpenAIEmbedder embedder = new OpenAIEmbedder(new OpenAIEmbedderConfig(), transport.client());

        assertArrayEquals(new float[] {0.25f, -1.5f}, embedder.create("x"));
    }

    @Test
    void azureEmbedderReturnsFullLengthEmbeddings() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(embeddingsResponse(createEmbeddingValues(0.1f)));
        AzureOpenAIEmbedderClient embedder = new AzureOpenAIEmbedderClient(transport.client(), "my-deployment");

        float[] result = embedder.create("Test input");

        assertEquals(1536, result.length);
        assertEquals("my-deployment", transport.getRequests().get(0).getBody().get("model").textValue());
    }

    @Test
    void configToStringDoesNotPrintTheApiKey() {
        OpenAIEmbedderConfig config = OpenAIEmbedderConfig.builder().apiKey("sk-secret-value").embeddingModel("m")
                .embeddingDim(8).build();

        String text = config.toString();

        assertFalse(text.contains("sk-secret-value"));
        assertTrue(text.contains("EmbeddingDim = 8"));
        assertTrue(text.contains("EmbeddingModel = m"));
        assertTrue(text.contains("ApiKey = ***"));
    }

    @Test
    void gatedEmbedderAsksTheGate() {
        FakeHttpTransport transport = new FakeHttpTransport().fallback(embeddingsResponse(createEmbeddingValues(0.1f)),
                200);
        GatedEmbedderClient gated = new GatedEmbedderClient(new OpenAIEmbedder(new OpenAIEmbedderConfig(),
                transport.client()));
        List<ModelCallKind> asked = new ArrayList<>();
        GraphitiCallContext refuse = GraphitiCallContext.builder("search").modelCallGate((call, token) -> {
            asked.add(call.getKind());
            return false;
        }).build();

        assertEquals(1024, gated.create("outside any operation").length);
        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(refuse)) {
            assertThrows(ModelCallRefusedException.class, () -> gated.create("x"));
            assertThrows(ModelCallRefusedException.class, () -> gated.createBatch(List.of("x")));
        }
        assertEquals(List.of(ModelCallKind.EMBEDDING, ModelCallKind.EMBEDDING), asked);
        assertEquals(1, transport.getRequests().size());
    }
}
