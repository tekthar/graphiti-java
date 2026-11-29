// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Llm/Fakes.cs (FakeHttpHandler).

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/** An HTTP transport that records requests and answers from a queue, so no network is used. */
public final class FakeHttpTransport implements HttpTransport {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** A request the transport received, with its body parsed. */
    public static final class Recorded {
        private final Request request;
        private final ObjectNode body;

        Recorded(Request request, ObjectNode body) {
            this.request = request;
            this.body = body;
        }

        public Request getRequest() {
            return request;
        }

        /** The URI path. */
        public String getPath() {
            return request.getUri().getPath();
        }

        public ObjectNode getBody() {
            return body;
        }
    }

    private final Deque<Response> responses = new ArrayDeque<>();
    private final List<Recorded> requests = Collections.synchronizedList(new ArrayList<>());
    private volatile Response fallback;

    /** Queues a 200 answer. */
    public FakeHttpTransport enqueue(String body) {
        return enqueue(body, 200);
    }

    /** Queues an answer. */
    public synchronized FakeHttpTransport enqueue(String body, int status) {
        responses.add(new Response(status, null, body));
        return this;
    }

    /** The answer used when the queue is empty. */
    public FakeHttpTransport fallback(String body, int status) {
        this.fallback = new Response(status, null, body);
        return this;
    }

    public List<Recorded> getRequests() {
        return requests;
    }

    @Override
    public Response send(Request request, CancellationToken cancellationToken) throws IOException {
        ObjectNode body = null;
        if (request.getBody() != null && !request.getBody().isEmpty()) {
            JsonNode node = MAPPER.readTree(request.getBody());
            body = node instanceof ObjectNode ? (ObjectNode) node : null;
        }
        Response response;
        synchronized (this) {
            requests.add(new Recorded(request, body));
            response = responses.poll();
            if (response == null) {
                response = fallback;
            }
        }
        if (response == null) {
            throw new IllegalStateException("No fake response queued.");
        }
        return response;
    }

    /** An API client that talks to this transport, with retries off. */
    public OpenAIApi client() {
        return OpenAIApi.builder().apiKey("test").baseUrl("https://fake.openai.test/v1").transport(this).maxRetries(0)
                .build();
    }
}
