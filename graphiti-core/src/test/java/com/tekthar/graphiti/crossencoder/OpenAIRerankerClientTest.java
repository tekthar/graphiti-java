// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/CrossEncoder/OpenAIRerankerClientTests.cs. Upstream v0.31.2 has no unit tests for
// openai_reranker_client.py; these follow its behaviour.

package com.tekthar.graphiti.crossencoder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.GraphitiCallContext;
import com.tekthar.graphiti.ModelCallKind;
import com.tekthar.graphiti.ModelCallRefusedException;
import com.tekthar.graphiti.llm.FakeHttpTransport;
import com.tekthar.graphiti.llm.FakeOpenAI;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.OpenAIClient;
import com.tekthar.graphiti.llm.RateLimitException;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

@SuppressWarnings("try") // Scopes are held, not referenced.
class OpenAIRerankerClientTest {
    private static String logprobResponse(String token, double logprob) {
        ObjectNode json = JsonNodeFactory.instance.objectNode();
        json.put("id", "chatcmpl-test");
        json.put("object", "chat.completion");
        json.put("created", 0);
        json.put("model", "gpt-4.1-mini");
        ObjectNode choice = json.putArray("choices").addObject();
        choice.put("index", 0);
        ObjectNode message = choice.putObject("message");
        message.put("role", "assistant");
        message.put("content", token);
        choice.put("finish_reason", "length");
        ObjectNode content = choice.putObject("logprobs").putArray("content").addObject();
        content.put("token", token);
        content.put("logprob", logprob);
        ArrayNode top = content.putArray("top_logprobs");
        ObjectNode first = top.addObject();
        first.put("token", token);
        first.put("logprob", logprob);
        ObjectNode second = top.addObject();
        second.put("token", token.equals("True") ? "False" : "True");
        second.put("logprob", -5.0);
        return json.toString();
    }

    @Test
    void rankScoresByLogprobAndSorts() {
        // One request at a time, so the queued answers line up with the passages.
        FakeHttpTransport transport = new FakeHttpTransport()
                .enqueue(logprobResponse("True", Math.log(0.9)))
                .enqueue(logprobResponse("False", Math.log(0.8)))
                .enqueue(logprobResponse(" true", Math.log(0.95)));
        OpenAIRerankerClient reranker = new OpenAIRerankerClient(new LLMConfig(), transport.client());
        reranker.setMaxConcurrency(1);

        List<RankedPassage> result = reranker.rank("What is the capital of France?",
                List.of("Paris is in France.", "Bananas are yellow.", "France's capital is Paris."));

        assertEquals(List.of("France's capital is Paris.", "Paris is in France.", "Bananas are yellow."),
                result.stream().map(RankedPassage::getPassage).collect(Collectors.toList()));
        assertEquals(0.95, result.get(0).getScore(), 1e-6);
        assertEquals(0.9, result.get(1).getScore(), 1e-6);
        assertEquals(0.2, result.get(2).getScore(), 1e-6);
    }

    @Test
    void rankSendsUpstreamRequest() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(logprobResponse("True", 0));
        OpenAIRerankerClient reranker = new OpenAIRerankerClient(new LLMConfig(), transport.client());

        reranker.rank("query text", List.of("passage text"));

        assertEquals(1, transport.getRequests().size());
        ObjectNode body = transport.getRequests().get(0).getBody();
        assertEquals(OpenAIRerankerClient.DEFAULT_MODEL, body.get("model").textValue());
        assertEquals(0, body.get("temperature").intValue());
        assertEquals(1, body.get("max_tokens").intValue());
        assertTrue(body.get("logprobs").booleanValue());
        assertEquals(2, body.get("top_logprobs").intValue());
        assertEquals(1, body.get("logit_bias").get("6432").intValue());
        assertEquals(1, body.get("logit_bias").get("7983").intValue());
        JsonNode messages = body.get("messages");
        assertEquals("You are an expert tasked with determining whether the passage is relevant to the query",
                messages.get(0).get("content").textValue());
        String indent = "                           ";
        assertEquals("\n" + indent + "Respond with \"True\" if PASSAGE is relevant to QUERY and \"False\" otherwise.\n"
                + indent + "<PASSAGE>\n" + indent + "passage text\n" + indent + "</PASSAGE>\n"
                + indent + "<QUERY>\n" + indent + "query text\n" + indent + "</QUERY>\n" + indent,
                messages.get(1).get("content").textValue());
    }

    @Test
    void rankUsesConfiguredModel() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(logprobResponse("True", 0));
        OpenAIRerankerClient reranker = new OpenAIRerankerClient(LLMConfig.builder().model("gpt-4o-mini").build(),
                transport.client());

        reranker.rank("q", List.of("p"));

        assertEquals("gpt-4o-mini", transport.getRequests().get(0).getBody().get("model").textValue());
    }

    @Test
    void rankSharesTheLlmClientsApiClient() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(logprobResponse("True", 0));
        OpenAIClient llm = new OpenAIClient(null, transport.client());
        OpenAIRerankerClient reranker = new OpenAIRerankerClient(null, llm);

        reranker.rank("q", List.of("p"));

        assertSame(llm.getClient(), reranker.getClient());
        assertEquals(1, transport.getRequests().size());
    }

    @Test
    void rankRateLimitIsTranslated() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(FakeOpenAI.error("slow down"), 429);
        OpenAIRerankerClient reranker = new OpenAIRerankerClient(new LLMConfig(), transport.client());

        assertThrows(RateLimitException.class, () -> reranker.rank("q", List.of("p")));
    }

    @Test
    void rankMissingLogprobsFails() {
        FakeHttpTransport transport = new FakeHttpTransport().enqueue(FakeOpenAI.chatCompletion("True"));
        OpenAIRerankerClient reranker = new OpenAIRerankerClient(new LLMConfig(), transport.client());

        // Upstream skips the score and then fails zip(strict=True).
        assertThrows(IllegalStateException.class, () -> reranker.rank("q", List.of("p")));
    }

    @Test
    void rankEmptyPassagesMakesNoCalls() {
        FakeHttpTransport transport = new FakeHttpTransport();
        OpenAIRerankerClient reranker = new OpenAIRerankerClient(new LLMConfig(), transport.client());

        assertTrue(reranker.rank("q", List.of()).isEmpty());
        assertTrue(transport.getRequests().isEmpty());
    }

    @Test
    void rankRunsPassagesConcurrently() {
        FakeHttpTransport transport = new FakeHttpTransport().fallback(logprobResponse("True", 0), 200);
        OpenAIRerankerClient reranker = new OpenAIRerankerClient(new LLMConfig(), transport.client());

        List<RankedPassage> result = reranker.rank("q", List.of("a", "b", "c", "d", "e"));

        assertEquals(5, result.size());
        assertEquals(5, transport.getRequests().size());
    }

    @Test
    void gatedCrossEncoderAsksTheGate() {
        FakeHttpTransport transport = new FakeHttpTransport().fallback(logprobResponse("True", 0), 200);
        GatedCrossEncoderClient gated = new GatedCrossEncoderClient(
                new OpenAIRerankerClient(new LLMConfig(), transport.client()));
        GraphitiCallContext refuse = GraphitiCallContext.builder("search")
                .modelCallGate((call, token) -> call.getKind() != ModelCallKind.RERANK).build();

        assertEquals(1, gated.rank("q", List.of("p")).size());
        try (GraphitiCallContext.Scope scope = GraphitiCallContext.begin(refuse)) {
            assertThrows(ModelCallRefusedException.class, () -> gated.rank("q", List.of("p")));
        }
        assertEquals(1, transport.getRequests().size());
    }
}
