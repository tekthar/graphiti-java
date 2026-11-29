// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Graphiti/GraphitiFakes.cs (ScriptedLlmClient, FakeLlmCall).

package com.tekthar.graphiti;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.LLMClientResponse;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.prompts.Message;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * An LLM client that answers with a function of the call and records every call and the ambient context. It overrides
 * only the provider call, so the base class's gate check, prompt scope and token accounting run as for a real client.
 */
final class ScriptedLlmClient extends LLMClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Function<Call, String> respond;
    final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
    volatile ToLongFunction<Call> inputTokensPerCall = call -> 10;
    volatile ToLongFunction<Call> outputTokensPerCall = call -> 5;

    ScriptedLlmClient(Function<Call, String> respond) {
        super(LLMConfig.builder().model("fake").build());
        this.respond = respond;
    }

    ScriptedLlmClient(String response) {
        this(call -> response);
    }

    ScriptedLlmClient tokens(long input, long output) {
        this.inputTokensPerCall = call -> input;
        this.outputTokensPerCall = call -> output;
        return this;
    }

    List<Call> snapshot() {
        synchronized (calls) {
            return new ArrayList<>(calls);
        }
    }

    @Override
    protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel, int maxTokens,
            ModelSize modelSize, String model, com.tekthar.graphiti.CancellationToken cancellationToken) {
        List<Message> copy = new ArrayList<>();
        for (Message m : messages) {
            copy.add(new Message(m.getRole(), m.getContent()));
        }
        Call call = new Call(copy, maxTokens, GraphitiCallContext.current(), cancellationToken);
        calls.add(call);
        String json = respond.apply(call);
        try {
            return new LLMClientResponse(MAPPER.readTree(json), inputTokensPerCall.applyAsLong(call),
                    outputTokensPerCall.applyAsLong(call));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** One LLM call the fake saw. */
    static final class Call {
        final List<Message> messages;
        final int maxTokens;
        final GraphitiCallContext context;
        final com.tekthar.graphiti.CancellationToken token;

        Call(List<Message> messages, int maxTokens, GraphitiCallContext context,
                com.tekthar.graphiti.CancellationToken token) {
            this.messages = messages;
            this.maxTokens = maxTokens;
            this.context = context;
            this.token = token;
        }

        String text() {
            List<String> parts = new ArrayList<>();
            for (Message m : messages) {
                parts.add(m.getContent());
            }
            return String.join("\n", parts);
        }

        String promptName() {
            return context == null ? null : context.getPromptName();
        }
    }
}
