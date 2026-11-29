// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Llm/AzureOpenAILLMClientTests.cs.

package com.tekthar.graphiti.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.prompts.Message;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AzureOpenAILLMClientTest {
    static final class DummyResponseModel {
        @JsonProperty(required = true)
        private String foo;

        private DummyResponseModel() {
        }
    }

    private static List<Message> messages() {
        return new ArrayList<>(Arrays.asList(new Message("system", "s"), new Message("user", "u")));
    }

    private static LLMConfig model(String model) {
        return LLMConfig.builder().model(model).build();
    }

    @Test
    void nonReasoningModelUsesStrictChatCompletionsSchema() {
        FakeHttpTransport transport = new FakeHttpTransport()
                .enqueue(FakeOpenAI.chatCompletion("{\"foo\": \"bar\"}", 5, 1));
        AzureOpenAILLMClient client = new AzureOpenAILLMClient(transport.client(), model("gpt-4o"));

        DummyResponseModel result = client.generateResponseAs(messages(), DummyResponseModel.class);

        assertEquals("bar", result.foo);
        assertEquals(1, transport.getRequests().size());
        assertTrue(transport.getRequests().get(0).getPath().endsWith("/chat/completions"));
        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals("json_schema", body.get("response_format").get("type").textValue());
        assertTrue(body.get("response_format").get("json_schema").get("strict").booleanValue());
        assertEquals(1, body.get("temperature").doubleValue());
        assertTrue(body.has("max_tokens"));
        assertEquals(new TokenUsage(5, 1), client.getTokenTracker().getTotalUsage());
    }

    @Test
    void reasoningModelUsesResponsesApiWithoutDefaultReasoning() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(FakeOpenAI.response("{\"foo\": \"bar\"}"));
        AzureOpenAILLMClient client = new AzureOpenAILLMClient(transport.client(), model("gpt-5-mini"));

        client.generateResponse(messages(), DummyResponseModel.class);

        assertEquals(1, transport.getRequests().size());
        assertTrue(transport.getRequests().get(0).getPath().endsWith("/responses"));
        ObjectNode body = transport.getRequests().get(0).getBody();
        assertFalse(body.has("reasoning"));
        assertFalse(body.has("temperature"));
        assertFalse(body.get("text").has("verbosity"));
    }

    @Test
    void chatRefusalIsReported() {
        String refusal = "{\"choices\": [{\"index\": 0, \"message\": {\"role\": \"assistant\", \"content\": null, "
                + "\"refusal\": \"no\"}, \"finish_reason\": \"stop\"}], \"usage\": {\"prompt_tokens\": 1, "
                + "\"completion_tokens\": 1}}";
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(refusal);
        AzureOpenAILLMClient client = new AzureOpenAILLMClient(transport.client(), model("gpt-4o"));

        assertThrows(RefusalException.class, () -> client.generateResponse(messages(), DummyResponseModel.class));
    }

    @Test
    void jsonModeReasoningModelOmitsTemperature() {
        FakeHttpTransport transport = new FakeHttpTransport().fallback(FakeOpenAI.chatCompletion("{}"), 200);
        AzureOpenAILLMClient client = new AzureOpenAILLMClient(transport.client(), model("o3-mini"));

        client.generateResponse(messages());

        ObjectNode body = transport.getRequests().get(0).getBody();
        assertFalse(body.has("temperature"));
        assertTrue(body.has("max_completion_tokens"));
    }
}
