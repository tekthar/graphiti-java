// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/llm_client/test_openai_client.py (Graphiti v0.31.2), by way of graphiti-net. The fake SDK client
// is replaced by a fake HTTP transport, so the tests check the JSON actually sent.

package com.tekthar.graphiti.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.crossencoder.OpenAIRerankerClient;
import com.tekthar.graphiti.prompts.Message;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@SuppressWarnings("try") // Scopes are held, not referenced.
class OpenAIClientTest {
    static final class DummyResponseModel {
        @JsonProperty(required = true)
        private String foo;

        private DummyResponseModel() {
        }

        String getFoo() {
            return foo;
        }
    }

    private static ArrayNode empty() {
        return JsonNodeFactory.instance.arrayNode();
    }

    private static FakeHttpTransport transport() {
        return new FakeHttpTransport().fallback(FakeOpenAI.response("{}"), 200);
    }

    private static List<Message> messages() {
        return new ArrayList<>(Arrays.asList(new Message("system", "system message"),
                new Message("user", "user message")));
    }

    private static LLMConfig model(String model) {
        return LLMConfig.builder().model(model).build();
    }

    @Test
    void defaultModelAndReasoningSentinel() {
        assertEquals("gpt-6-luna", BaseOpenAIClient.DEFAULT_MODEL);
        assertEquals("auto", BaseOpenAIClient.DEFAULT_REASONING);
    }

    static Stream<Arguments> reasoningEfforts() {
        return Stream.of(
                // GPT 5.1+ and later major versions use 'none'.
                Arguments.of("gpt-5.1", "auto", "none"),
                Arguments.of("gpt-5.4-mini", "auto", "none"),
                Arguments.of("gpt-5.5", "auto", "none"),
                Arguments.of("gpt-5.5-2026-04-23", "auto", "none"),
                Arguments.of("gpt-5.6-luna", "auto", "none"),
                Arguments.of("gpt-6-luna", "auto", "none"),
                Arguments.of("gpt-6.1-sol", "auto", "none"),
                // The original GPT-5 family and o-series models use 'minimal'.
                Arguments.of("gpt-5", "auto", "minimal"),
                Arguments.of("gpt-5-mini", "auto", "minimal"),
                Arguments.of("gpt-5-nano", "auto", "minimal"),
                Arguments.of("gpt-5-2025-08-07", "auto", "minimal"),
                Arguments.of("o3", "auto", "minimal"),
                // Non-reasoning model: the value is ignored by the caller.
                Arguments.of("gpt-4.1", "auto", "minimal"),
                // Explicit values always pass through unchanged.
                Arguments.of("gpt-5.5", "high", "high"),
                Arguments.of("gpt-5", "low", "low"),
                Arguments.of("gpt-5.5", null, null));
    }

    @ParameterizedTest
    @MethodSource("reasoningEfforts")
    void resolveReasoningEffort(String model, String reasoning, String expected) {
        assertEquals(expected, BaseOpenAIClient.resolveReasoningEffort(model, reasoning));
    }

    static Stream<Arguments> reasoningModels() {
        return Stream.of(
                Arguments.of("gpt-5", true),
                Arguments.of("gpt-5-nano", true),
                Arguments.of("gpt-5.5", true),
                Arguments.of("gpt-6-luna", true),
                Arguments.of("gpt-6.1-sol", true),
                Arguments.of("o1", true),
                Arguments.of("o3-mini", true),
                Arguments.of("gpt-4.1-mini", false),
                Arguments.of("gpt-4o-mini", false));
    }

    @ParameterizedTest
    @MethodSource("reasoningModels")
    void isReasoningModel(String model, boolean expected) {
        assertEquals(expected, BaseOpenAIClient.isReasoningModel(model));
    }

    @Test
    void defaultModelForSizeIsGpt6Luna() {
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport().client());
        assertEquals("gpt-6-luna", client.getModelForSize(ModelSize.MEDIUM, null));
        assertEquals("gpt-6-luna", client.getModelForSize(ModelSize.SMALL, null));
        assertEquals("override", client.getModelForSize(ModelSize.SMALL, "override"));
    }

    @Test
    void configuredModelsAreUsed() {
        OpenAIClient client = new OpenAIClient(LLMConfig.builder().model("big").smallModel("small").build(),
                transport().client());
        assertEquals("big", client.getModelForSize(ModelSize.MEDIUM, null));
        assertEquals("small", client.getModelForSize(ModelSize.SMALL, null));
    }

    @Test
    void defaultRerankerModelIsGpt41Mini() {
        assertEquals("gpt-4.1-mini", OpenAIRerankerClient.DEFAULT_MODEL);
    }

    @Test
    void cacheIsNotSupported() {
        assertThrows(UnsupportedOperationException.class, () -> new OpenAIClient(null, true, transport().client(),
                LLMConfig.DEFAULT_MAX_TOKENS, BaseOpenAIClient.DEFAULT_REASONING, BaseOpenAIClient.DEFAULT_VERBOSITY));
    }

    @Test
    void gpt55StructuredCompletionSendsNoneEffortAndNoTemperature() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport.client());

        client.createStructuredCompletion("gpt-5.5", empty(), 0.5, 64, DummyResponseModel.class,
                BaseOpenAIClient.DEFAULT_REASONING, "low", CancellationToken.NONE);

        assertEquals(1, transport.getRequests().size());
        FakeHttpTransport.Recorded request = transport.getRequests().get(0);
        assertTrue(request.getPath().endsWith("/responses"));
        assertEquals("Bearer test", request.getRequest().getHeaders().get("Authorization"));
        ObjectNode body = request.getBody();
        assertEquals("gpt-5.5", body.get("model").textValue());
        assertEquals(64, body.get("max_output_tokens").intValue());
        // Reasoning models do not accept temperature.
        assertFalse(body.has("temperature"));
        // 'auto' resolves to 'none' for gpt-5.5.
        assertEquals("none", body.get("reasoning").get("effort").textValue());
        assertEquals("low", body.get("text").get("verbosity").textValue());
        assertFalse(body.has("prompt_cache_options"));

        JsonNode format = body.get("text").get("format");
        assertEquals("json_schema", format.get("type").textValue());
        assertEquals("DummyResponseModel", format.get("name").textValue());
        assertTrue(format.get("strict").booleanValue());
        assertFalse(format.get("schema").get("additionalProperties").booleanValue());
        assertEquals("foo", format.get("schema").get("required").get(0).textValue());
    }

    static Stream<Arguments> reasoningFields() {
        return Stream.of(
                Arguments.of("gpt-6-luna", "none"),
                Arguments.of("gpt-5.5", "none"),
                Arguments.of("gpt-4.1-mini", null));
    }

    @ParameterizedTest
    @MethodSource("reasoningFields")
    void structuredCompletionUsesReasoningFieldsForModel(String model, String expectedEffort) {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport.client());

        client.createStructuredCompletion(model, empty(), 0.5, 64, DummyResponseModel.class, "auto", null,
                CancellationToken.NONE);

        ObjectNode body = transport.getRequests().get(0).getBody();
        if (expectedEffort == null) {
            assertFalse(body.has("reasoning"));
            assertEquals(0.5, body.get("temperature").doubleValue());
            assertFalse(body.has("prompt_cache_options"));
        } else {
            assertEquals(expectedEffort, body.get("reasoning").get("effort").textValue());
            assertFalse(body.has("temperature"));
            if (model.equals("gpt-6-luna")) {
                assertEquals("explicit", body.get("prompt_cache_options").get("mode").textValue());
            } else {
                assertFalse(body.has("prompt_cache_options"));
            }
        }
    }

    @Test
    void explicitReasoningOverridesAuto() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport.client());

        client.createStructuredCompletion("gpt-5.5", empty(), null, 64, DummyResponseModel.class, "high", "low",
                CancellationToken.NONE);

        assertEquals("high", transport.getRequests().get(0).getBody().get("reasoning").get("effort").textValue());
    }

    @Test
    void nonReasoningModelOmitsReasoningAndKeepsTemperature() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport.client());

        client.createStructuredCompletion("gpt-4.1", empty(), 0.4, 64, DummyResponseModel.class,
                BaseOpenAIClient.DEFAULT_REASONING, "low", CancellationToken.NONE);

        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals(0.4, body.get("temperature").doubleValue(), 1e-5);
        assertFalse(body.has("reasoning"));
        assertFalse(body.get("text").has("verbosity"));
    }

    @Test
    void emptyStringReasoningIsNotSent() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport.client());

        client.createStructuredCompletion("gpt-5.5", empty(), null, 64, DummyResponseModel.class, "", "low",
                CancellationToken.NONE);

        assertFalse(transport.getRequests().get(0).getBody().has("reasoning"));
    }

    @Test
    void originalGpt5FamilyDefaultsToMinimal() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport.client());

        client.createStructuredCompletion("gpt-5", empty(), 0.5, 64, DummyResponseModel.class,
                BaseOpenAIClient.DEFAULT_REASONING, "low", CancellationToken.NONE);

        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals("minimal", body.get("reasoning").get("effort").textValue());
        assertFalse(body.has("temperature"));
    }

    static Stream<Arguments> completionOptions() {
        // Deviation from upstream: upstream sends max_tokens to every model but gpt-6, which the API rejects for the
        // GPT-5 family and o-series. The port uses max_completion_tokens for every reasoning model.
        return Stream.of(
                Arguments.of("gpt-6-luna", "max_completion_tokens", true),
                Arguments.of("gpt-5.5", "max_completion_tokens", false),
                Arguments.of("gpt-4.1-mini", "max_tokens", false));
    }

    @ParameterizedTest
    @MethodSource("completionOptions")
    void createCompletionModelSpecificOptions(String model, String expectedTokenLimit, boolean cacheOptions) {
        FakeHttpTransport transport = new FakeHttpTransport().fallback(FakeOpenAI.chatCompletion("{}"), 200);
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport.client());

        client.createCompletion(model, empty(), 0.5, 64, null, CancellationToken.NONE);

        assertEquals(1, transport.getRequests().size());
        FakeHttpTransport.Recorded request = transport.getRequests().get(0);
        assertTrue(request.getPath().endsWith("/chat/completions"));
        ObjectNode body = request.getBody();
        if (model.equals("gpt-4.1-mini")) {
            assertEquals(0.5, body.get("temperature").doubleValue());
        } else {
            assertFalse(body.has("temperature"));
        }
        assertEquals("json_object", body.get("response_format").get("type").textValue());
        assertEquals(64, body.get(expectedTokenLimit).intValue());
        String other = expectedTokenLimit.equals("max_completion_tokens") ? "max_tokens" : "max_completion_tokens";
        assertFalse(body.has(other));
        assertEquals(cacheOptions, body.has("prompt_cache_options"));
    }

    @Test
    void createCompletionKeepsTemperatureForNonReasoningModel() {
        FakeHttpTransport transport = new FakeHttpTransport().fallback(FakeOpenAI.chatCompletion("{}"), 200);
        OpenAIClient client = new OpenAIClient(new LLMConfig(), transport.client());

        client.createCompletion("gpt-4.1", empty(), 0.4, 64, null, CancellationToken.NONE);

        assertEquals(0.4, transport.getRequests().get(0).getBody().get("temperature").doubleValue(), 1e-5);
    }

    @Test
    void generateResponseStructuredParsesOutputAndTracksTokens() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());
        transport.enqueue(FakeOpenAI.response("{\"foo\": \"bar\"}", 120, 8, null));
        List<Message> messages = messages();

        DummyResponseModel result = client.generateResponseAs(messages, DummyResponseModel.class,
                GenerateOptions.forPrompt("test.prompt"));

        assertEquals("bar", result.getFoo());
        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals("gpt-5-mini", body.get("model").textValue());
        assertEquals(LLMConfig.DEFAULT_MAX_TOKENS, body.get("max_output_tokens").intValue());
        JsonNode input = body.get("input");
        assertEquals("system", input.get(0).get("role").textValue());
        assertTrue(input.get(0).get("content").textValue().endsWith(LLMClient.defaultExtractionLanguageInstruction()));
        // Native structured output: the schema isn't written into the prompt.
        assertEquals("user message", input.get(1).get("content").textValue());

        PromptTokenUsage usage = client.getTokenTracker().getUsage().get("test.prompt");
        assertEquals(1, usage.getCallCount());
        assertEquals(120, usage.getTotalInputTokens());
        assertEquals(8, usage.getTotalOutputTokens());
    }

    @Test
    void generateResponseRecordsUsageInTheCallContextAndAsksTheGate() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());
        transport.enqueue(FakeOpenAI.response("{\"foo\": \"bar\"}", 3, 4, null));
        GraphitiCallContext allow = GraphitiCallContext.builder("add_episode").build();
        GraphitiCallContext refuse = GraphitiCallContext.builder("add_episode")
                .modelCallGate((call, token) -> false).build();

        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(allow)) {
            client.generateResponse(messages(), DummyResponseModel.class, GenerateOptions.forPrompt("p"));
        }
        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(refuse)) {
            assertThrows(ModelCallRefusedException.class,
                    () -> client.generateResponse(messages(), DummyResponseModel.class, GenerateOptions.forPrompt("p")));
        }

        assertEquals(7, allow.getUsage().getTotalUsage().getTotalTokens());
        assertEquals(1, transport.getRequests().size());
    }

    @Test
    void generateResponseWithoutResponseModelUsesJsonMode() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(FakeOpenAI.chatCompletion("{\"any\": \"thing\"}", 10, 2));
        OpenAIClient client = new OpenAIClient(model("gpt-4.1-mini"), transport.client());

        JsonNode result = client.generateResponse(messages());

        assertEquals("thing", result.get("any").textValue());
        assertEquals(new TokenUsage(10, 2), client.getTokenTracker().getTotalUsage());
        assertEquals(1, transport.getRequests().get(0).getBody().get("temperature").doubleValue());
    }

    @Test
    void generateResponseAsksAgainWithErrorContextAfterInvalidJson() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());
        transport.enqueue(FakeOpenAI.response("not json"));
        transport.enqueue(FakeOpenAI.response("{\"foo\": \"fixed\"}"));
        List<Message> messages = messages();

        JsonNode result = client.generateResponse(messages, DummyResponseModel.class);

        assertEquals("fixed", result.get("foo").textValue());
        assertEquals(2, transport.getRequests().size());
        JsonNode retryInput = transport.getRequests().get(1).getBody().get("input");
        assertEquals(3, retryInput.size());
        String errorContext = retryInput.get(2).get("content").textValue();
        assertTrue(errorContext.startsWith("The previous response attempt was invalid. Error type: "), errorContext);
        assertEquals(3, messages.size());
    }

    @Test
    void generateResponseGivesUpAfterMaxRetries() {
        FakeHttpTransport transport = new FakeHttpTransport().fallback(FakeOpenAI.response("still not json"), 200);
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());

        assertThrows(JsonResponseException.class, () -> client.generateResponse(messages(), DummyResponseModel.class));
        assertEquals(BaseOpenAIClient.MAX_RETRIES + 1, transport.getRequests().size());
    }

    @Test
    void generateResponseRateLimitIsTranslatedAndNotRetried() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());
        transport.enqueue(FakeOpenAI.error("slow down", "rate_limit_error"), 429);

        assertThrows(RateLimitException.class, () -> client.generateResponse(messages(), DummyResponseModel.class));
        assertEquals(1, transport.getRequests().size());
    }

    @Test
    void generateResponseRefusalIsNotRetried() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());
        transport.enqueue(FakeOpenAI.response("", 0, 0, "I can't help with that."));

        RefusalException error = assertThrows(RefusalException.class,
                () -> client.generateResponse(messages(), DummyResponseModel.class));
        assertEquals("I can't help with that.", error.getMessage());
        assertEquals(1, transport.getRequests().size());
    }

    @Test
    void generateResponseServerErrorIsLeftToTheHttpClient() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());
        transport.enqueue(FakeOpenAI.error("boom", "server_error"), 500);

        ApiStatusException error = assertThrows(ApiStatusException.class,
                () -> client.generateResponse(messages(), DummyResponseModel.class));
        assertEquals(500, error.getStatusCode());
        assertEquals(1, transport.getRequests().size());
    }

    @Test
    void theHttpClientRetriesServerErrors() {
        FakeHttpTransport transport = transport();
        OpenAIApi api = OpenAIApi.builder().apiKey("k").baseUrl("https://fake.openai.test/v1/").transport(transport)
                .maxRetries(2).build();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), api);
        transport.enqueue(FakeOpenAI.error("boom", "server_error"), 503);
        transport.enqueue("{}", 429);
        transport.enqueue(FakeOpenAI.response("{\"foo\": \"ok\"}"));

        JsonNode result = client.generateResponse(messages(), DummyResponseModel.class);

        assertEquals("ok", result.get("foo").textValue());
        assertEquals(3, transport.getRequests().size());
        assertEquals("https://fake.openai.test/v1/responses", transport.getRequests().get(0).getRequest().getUri()
                .toString());
    }

    @Test
    void generateResponseAttributeExtractionAddsPreamble() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());
        transport.enqueue(FakeOpenAI.response("{\"foo\": \"x\"}"));

        client.generateResponse(messages(), DummyResponseModel.class,
                GenerateOptions.builder().attributeExtraction(true).build());

        String system = transport.getRequests().get(0).getBody().get("input").get(0).get("content").textValue();
        assertTrue(system.contains("ATTRIBUTE EXTRACTION:"));
    }

    @Test
    void assistantMessagesAreNotSent() {
        FakeHttpTransport transport = transport();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), transport.client());
        transport.enqueue(FakeOpenAI.response("{\"foo\": \"x\"}"));

        client.generateResponse(new ArrayList<>(List.of(new Message("system", "s"), new Message("assistant", "a"),
                new Message("user", "u"))), DummyResponseModel.class);

        List<String> roles = new ArrayList<>();
        transport.getRequests().get(0).getBody().get("input").forEach(m -> roles.add(m.get("role").textValue()));
        assertEquals(List.of("system", "user"), roles);
    }

    @Test
    void explicitApiKeyAndBaseUrlAreAccepted() {
        // An explicit key is always accepted; creating a client makes no request.
        OpenAIClient client = new OpenAIClient(
                LLMConfig.builder().apiKey("sk-test").baseUrl("http://localhost:11434/v1").build());
        assertNotNull(client.getClient());
        assertEquals("http://localhost:11434/v1", client.getClient().getBaseUrl());
    }

    @Test
    void jsonResponseEmptyContentReadsAsEmptyObject() throws Exception {
        TestableOpenAIClient client = new TestableOpenAIClient();
        LLMClientResponse response = client.handleJson(new ObjectMapper().readTree(FakeOpenAI.chatCompletion(null)));
        assertTrue(response.getResponse().isObject());
        assertEquals(0, response.getResponse().size());
    }

    @Test
    void cancellationAbortsTheRequest() {
        CancellationToken token = new CancellationToken();
        HttpTransport blocking = (request, t) -> {
            t.cancel();
            t.throwIfCancellationRequested();
            throw new AssertionError("unreachable");
        };
        OpenAIApi api = OpenAIApi.builder().apiKey("k").transport(blocking).maxRetries(3).build();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), api);

        assertThrows(CancellationException.class,
                () -> client.generateResponse(messages(), DummyResponseModel.class, GenerateOptions.DEFAULT, token));
    }

    @Test
    void azureDeploymentUrlsUseTheApiKeyHeader() {
        FakeHttpTransport transport = new FakeHttpTransport().fallback(FakeOpenAI.chatCompletion("{}"), 200);
        OpenAIApi api = OpenAIApi.builder().apiKey("azure-key").azure("https://res.openai.azure.com/", "2024-10-21")
                .transport(transport).maxRetries(0).build();

        api.chatCompletions("my deployment", JsonNodeFactory.instance.objectNode(), CancellationToken.NONE);
        api.responses(JsonNodeFactory.instance.objectNode(), CancellationToken.NONE);

        HttpTransport.Request chat = transport.getRequests().get(0).getRequest();
        assertEquals("https://res.openai.azure.com/openai/deployments/my%20deployment/chat/completions"
                + "?api-version=2024-10-21", chat.getUri().toString());
        assertEquals("azure-key", chat.getHeaders().get("api-key"));
        assertFalse(chat.getHeaders().containsKey("Authorization"));
        assertEquals("https://res.openai.azure.com/openai/responses?api-version=2024-10-21",
                transport.getRequests().get(1).getRequest().getUri().toString());
    }

    @Test
    void errorMessagesNameTheStatusAndTheApiError() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(FakeOpenAI.error("bad model"), 400);
        ApiStatusException error = assertThrows(ApiStatusException.class, () -> transport.client()
                .chatCompletions("m", JsonNodeFactory.instance.objectNode(), CancellationToken.NONE));

        assertEquals(400, error.getStatusCode());
        assertEquals("HTTP 400 (invalid_request_error: bad model)", error.getMessage());
    }

    @Test
    void connectionFailuresThrowApiConnectionException() {
        HttpTransport failing = (request, token) -> {
            throw new java.io.IOException("refused");
        };
        OpenAIApi api = OpenAIApi.builder().apiKey("k").transport(failing).maxRetries(0).build();
        OpenAIClient client = new OpenAIClient(model("gpt-5-mini"), api);

        assertThrows(ApiConnectionException.class, () -> client.generateResponse(messages(), DummyResponseModel.class));
    }

    private static final class TestableOpenAIClient extends OpenAIClient {
        TestableOpenAIClient() {
            super(new LLMConfig(), new FakeHttpTransport().client());
        }

        LLMClientResponse handleJson(JsonNode response) {
            return handleJsonResponse(response);
        }
    }
}
