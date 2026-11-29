// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Llm/Fakes.cs (MockLLMClient).

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.prompts.Message;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

/**
 * A minimal concrete {@link LLMClient} that answers from a queue, for testing the base class and code that calls an
 * LLM. Thread-safe.
 */
public final class MockLLMClient extends LLMClient {
    private final Deque<Supplier<LLMClientResponse>> responses = new ArrayDeque<>();
    private final List<List<Message>> calls = Collections.synchronizedList(new ArrayList<>());
    private final List<Duration> delays = Collections.synchronizedList(new ArrayList<>());

    public MockLLMClient() {
        this((LLMConfig) null);
    }

    public MockLLMClient(LLMConfig config) {
        super(config);
        setRetrySleeper((delay, token) -> delays.add(delay));
    }

    public MockLLMClient(LLMConfig config, LLMCache cache) {
        super(config, cache);
    }

    /** The delays the retry loop waited. */
    public List<Duration> getDelays() {
        return delays;
    }

    /** Copies of the messages each provider call received. */
    public List<List<Message>> getCalls() {
        return calls;
    }

    public MockLLMClient enqueue(String json) {
        return enqueue(json, 0, 0);
    }

    public synchronized MockLLMClient enqueue(String json, long inputTokens, long outputTokens) {
        responses.add(() -> new LLMClientResponse(parseJson(json), inputTokens, outputTokens));
        return this;
    }

    public synchronized MockLLMClient enqueueError(RuntimeException exception) {
        responses.add(() -> {
            throw exception;
        });
        return this;
    }

    @Override
    protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel, int maxTokens,
            ModelSize modelSize, String model, CancellationToken cancellationToken) {
        List<Message> copy = new ArrayList<>();
        for (Message m : messages) {
            copy.add(new Message(m.getRole(), m.getContent()));
        }
        Supplier<LLMClientResponse> next;
        synchronized (this) {
            calls.add(copy);
            next = responses.poll();
        }
        if (next == null) {
            throw new IllegalStateException("No mock response queued.");
        }
        return next.get();
    }
}
