// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/llm_client/test_openai_generic_client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.prompts.Message;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class OpenAIGenericClientTest {
    static final class ResponseModel {
        @JsonProperty(required = true)
        private String foo;

        private ResponseModel() {
        }
    }

    private static List<Message> messages() {
        return new ArrayList<>(Arrays.asList(new Message("system", "system message"),
                new Message("user", "user message")));
    }

    private FakeHttpTransport transport;

    private TestableGenericClient makeClient() {
        return makeClient("{\"foo\": \"bar\"}", 200, StructuredOutputMode.JSON_SCHEMA);
    }

    private TestableGenericClient makeClient(String content, int status, StructuredOutputMode mode) {
        String body = status == 200 ? FakeOpenAI.chatCompletion(content, 11, 4) : FakeOpenAI.error("error");
        transport = new FakeHttpTransport().fallback(body, status);
        TestableGenericClient client = new TestableGenericClient(
                LLMConfig.builder().apiKey("test").model("test-model").build(), transport.client(), mode);
        client.setRetrySleeper((delay, token) -> {
        });
        return client;
    }

    private String lastUserContent(ObjectNode body) {
        JsonNode messages = body.get("messages");
        return messages.get(messages.size() - 1).get("content").textValue();
    }

    @Test
    void defaultsToJsonSchemaResponseFormat() {
        TestableGenericClient client = makeClient();

        client.generateResponse(messages(), ResponseModel.class);

        JsonNode responseFormat = transport.getRequests().get(0).getBody().get("response_format");
        assertEquals("json_schema", responseFormat.get("type").textValue());
        assertEquals("ResponseModel", responseFormat.get("json_schema").get("name").textValue());
        assertEquals(ResponseModelSchema.getSchema(ResponseModel.class), responseFormat.get("json_schema").get("schema"));
        assertFalse(responseFormat.get("json_schema").has("strict"));
    }

    @Test
    void jsonSchemaModeDoesNotInjectSchemaIntoPrompt() {
        TestableGenericClient client = makeClient();

        client.generateResponse(messages(), ResponseModel.class);

        assertFalse(lastUserContent(transport.getRequests().get(0).getBody())
                .contains("Respond with a JSON object in the following format"));
    }

    @Test
    void jsonObjectModeUsesJsonObjectAndInjectsSchema() {
        TestableGenericClient client = makeClient("{\"foo\": \"bar\"}", 200, StructuredOutputMode.JSON_OBJECT);

        client.generateResponse(messages(), ResponseModel.class);

        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals("json_object", body.get("response_format").get("type").textValue());
        // The schema must be injected into the prompt since the API will not enforce it.
        String sentUserContent = lastUserContent(body);
        assertTrue(sentUserContent.contains("Respond with a JSON object in the following format"));
        assertTrue(sentUserContent.contains(ResponseModelSchema.serialize(ResponseModel.class)));
    }

    @Test
    void noResponseModelUsesJsonObjectWithoutInjection() {
        TestableGenericClient client = makeClient("{\"any\": \"thing\"}", 200, StructuredOutputMode.JSON_SCHEMA);

        JsonNode result = client.generateResponse(messages());

        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals("json_object", body.get("response_format").get("type").textValue());
        assertFalse(lastUserContent(body).contains("Respond with a JSON object in the following format"));
        assertEquals("thing", result.get("any").textValue());
    }

    @Test
    void sendsModelTemperatureAndMaxTokens() {
        TestableGenericClient client = makeClient();

        client.generateResponse(messages(), ResponseModel.class, GenerateOptions.builder().maxTokens(321).build());

        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals("test-model", body.get("model").textValue());
        assertEquals(1, body.get("temperature").doubleValue());
        assertEquals(321, body.get("max_tokens").intValue());
    }

    @Test
    void rateLimitErrorIsTranslated() {
        TestableGenericClient client = makeClient(null, 429, StructuredOutputMode.JSON_SCHEMA);

        // Asserted at the single-call level, as upstream does, to keep the retry wrapper out of it.
        assertThrows(RateLimitException.class, () -> client.callOnce(messages(), ResponseModel.class));
    }

    @Test
    void rateLimitIsRetriedWithBackoff() {
        TestableGenericClient client = makeClient(null, 429, StructuredOutputMode.JSON_SCHEMA);

        assertThrows(RateLimitException.class, () -> client.generateResponse(messages(), ResponseModel.class));
        assertEquals(LLMClient.RETRY_ATTEMPTS, transport.getRequests().size());
    }

    @Test
    void emptyContentRaisesEmptyResponseError() {
        TestableGenericClient client = makeClient("", 200, StructuredOutputMode.JSON_SCHEMA);

        assertThrows(EmptyResponseException.class, () -> client.callOnce(messages(), ResponseModel.class));
    }

    @Test
    void emptyResponseErrorIsRetryable() {
        assertTrue(LLMClient.isServerOrRetryError(new EmptyResponseException("empty")));
    }

    @Test
    void stripsMarkdownCodeFenceBeforeParsing() {
        TestableGenericClient client = makeClient("```json\n{\"foo\": \"bar\"}\n```", 200,
                StructuredOutputMode.JSON_SCHEMA);

        JsonNode result = client.generateResponse(messages(), ResponseModel.class);

        assertEquals("bar", result.get("foo").textValue());
    }

    @Test
    void nonRetryableErrorIsNotRetried() {
        TestableGenericClient client = makeClient(null, 400, StructuredOutputMode.JSON_SCHEMA);

        assertThrows(ApiStatusException.class, () -> client.generateResponse(messages(), ResponseModel.class));
        assertEquals(1, transport.getRequests().size());
    }

    @Test
    void serverErrorIsRetried() {
        TestableGenericClient client = makeClient(null, 503, StructuredOutputMode.JSON_SCHEMA);

        assertThrows(ApiStatusException.class, () -> client.generateResponse(messages(), ResponseModel.class));
        assertEquals(LLMClient.RETRY_ATTEMPTS, transport.getRequests().size());
    }

    @Test
    void recordsTokenUsage() {
        TestableGenericClient client = makeClient();

        client.generateResponse(messages(), ResponseModel.class, GenerateOptions.forPrompt("dedupe_nodes.nodes"));

        PromptTokenUsage usage = client.getTokenTracker().getUsage().get("dedupe_nodes.nodes");
        assertEquals(11, usage.getTotalInputTokens());
        assertEquals(4, usage.getTotalOutputTokens());
    }

    @Test
    void cacheIsNotSupported() {
        assertThrows(UnsupportedOperationException.class, () -> new OpenAIGenericClient(null, true,
                new FakeHttpTransport().client(), 16384, StructuredOutputMode.JSON_SCHEMA));
    }

    /** Exposes one call without retries, like upstream's tests calling {@code _generate_response}. */
    static final class TestableGenericClient extends OpenAIGenericClient {
        TestableGenericClient(LLMConfig config, OpenAIApi client, StructuredOutputMode mode) {
            super(config, client, mode);
        }

        JsonNode callOnce(List<Message> messages, Class<?> responseModel) {
            return generateResponseCore(messages, responseModel, getMaxTokens(), ModelSize.MEDIUM, null,
                    CancellationToken.NONE).getResponse();
        }
    }
}
