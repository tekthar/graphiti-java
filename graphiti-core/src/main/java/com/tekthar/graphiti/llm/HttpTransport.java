// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: the seam graphiti-net gets from the OpenAI SDK's pluggable pipeline transport.

package com.tekthar.graphiti.llm;

import com.tekthar.graphiti.CancellationToken;
import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Sends one HTTP request. {@link OpenAIApi} sends every provider request through one; the default is
 * {@link JdkHttpTransport} over {@code java.net.http}. Tests and hosts with their own HTTP stack (proxies, metrics)
 * supply their own.
 */
@FunctionalInterface
public interface HttpTransport {
    /**
     * Sends the request and returns the response, whatever its status.
     *
     * @param request the request
     * @param cancellationToken aborts the request when it fires
     * @return the response
     * @throws IOException the request could not be sent or no response arrived
     * @throws java.util.concurrent.CancellationException the token fired
     */
    Response send(Request request, CancellationToken cancellationToken) throws IOException;

    /** An HTTP request. Immutable. */
    final class Request {
        private final String method;
        private final URI uri;
        private final Map<String, String> headers;
        private final String body;

        public Request(String method, URI uri, Map<String, String> headers, String body) {
            this.method = Objects.requireNonNull(method, "method");
            this.uri = Objects.requireNonNull(uri, "uri");
            this.headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
            this.body = body;
        }

        /** {@code GET} or {@code POST}. */
        public String getMethod() {
            return method;
        }

        public URI getUri() {
            return uri;
        }

        /** Request headers, by name. */
        public Map<String, String> getHeaders() {
            return headers;
        }

        /** The JSON body, or {@code null}. */
        public String getBody() {
            return body;
        }

        @Override
        public String toString() {
            return method + " " + uri;
        }
    }

    /** An HTTP response. Immutable. */
    final class Response {
        private final int statusCode;
        private final Map<String, List<String>> headers;
        private final String body;

        public Response(int statusCode, Map<String, List<String>> headers, String body) {
            this.statusCode = statusCode;
            this.headers = headers == null ? Collections.emptyMap() : Collections.unmodifiableMap(headers);
            this.body = body == null ? "" : body;
        }

        public int getStatusCode() {
            return statusCode;
        }

        /** Response headers, by name as the server sent it. */
        public Map<String, List<String>> getHeaders() {
            return headers;
        }

        /** The first value of a header, matched case-insensitively, or {@code null}. */
        public String header(String name) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name) && !entry.getValue().isEmpty()) {
                    return entry.getValue().get(0);
                }
            }
            return null;
        }

        public String getBody() {
            return body;
        }
    }
}
