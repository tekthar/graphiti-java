// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition, standing in for the OpenAI .NET SDK client graphiti-net sends requests through (see
// graphiti-net's Llm/OpenAIWire.cs).

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A minimal client for the OpenAI REST API (and OpenAI-compatible and Azure OpenAI endpoints): it POSTs JSON bodies
 * to {@code /chat/completions}, {@code /responses} and {@code /embeddings} and returns the parsed response. The
 * request bodies are built by the LLM, embedder and reranker clients, field for field as upstream's Python SDK sends
 * them.
 *
 * <p>Like the OpenAI SDKs, it retries requests that fail with HTTP 408, 429, 500, 502, 503 or 504, or without a
 * response, up to {@link Builder#maxRetries(int)} times with exponential backoff, honouring {@code retry-after}.
 * Other errors throw {@link ApiStatusException}; connection failures throw {@link ApiConnectionException}.
 *
 * <p>Create one with {@link #builder()}: OpenAI by default ({@code Authorization: Bearer} with the API key, base URL
 * {@code https://api.openai.com/v1}); {@link Builder#azure(String, String)} for an Azure OpenAI resource (an
 * {@code api-key} header, {@code /openai/deployments/{deployment}/...?api-version=...} URLs, where the model is the
 * deployment name); or {@link Builder#azureV1(String)} for Azure's v1 endpoint ({@code /openai/v1/...} with an
 * {@code api-key} header). Thread-safe.
 */
public final class OpenAIApi {
    /** The environment variable the API key falls back to. */
    public static final String API_KEY_ENVIRONMENT_VARIABLE = "OPENAI_API_KEY";

    /** The environment variable the base URL falls back to. */
    public static final String BASE_URL_ENVIRONMENT_VARIABLE = "OPENAI_BASE_URL";

    /** OpenAI's API. */
    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";

    /** The default Azure OpenAI API version: one that has the Responses API. */
    public static final String DEFAULT_AZURE_API_VERSION = "2025-04-01-preview";

    /** The default number of retries, as the OpenAI .NET SDK. */
    public static final int DEFAULT_MAX_RETRIES = 3;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private enum Style {
        OPENAI,
        AZURE_DEPLOYMENTS,
        AZURE_V1
    }

    private final Style style;
    private final String baseUrl;
    private final String apiKey;
    private final String apiVersion;
    private final HttpTransport transport;
    private final int maxRetries;
    private final Map<String, String> extraHeaders;

    private OpenAIApi(Builder b, Style style, String baseUrl, String apiKey) {
        this.style = style;
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.apiKey = apiKey;
        this.apiVersion = b.apiVersion;
        this.transport = b.transport != null ? b.transport : new JdkHttpTransport();
        this.maxRetries = b.maxRetries;
        this.extraHeaders = new LinkedHashMap<>(b.headers);
    }

    /** A builder for an OpenAI client. */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * An OpenAI client the way {@code AsyncOpenAI(api_key=..., base_url=...)} makes one: the key falls back to
     * {@code OPENAI_API_KEY} and the URL to {@code OPENAI_BASE_URL}, then to OpenAI.
     *
     * @throws IllegalStateException there is no API key
     */
    public static OpenAIApi create(String apiKey, String baseUrl) {
        return builder().apiKey(apiKey).baseUrl(baseUrl).build();
    }

    /** The base URL requests go to. */
    public String getBaseUrl() {
        return baseUrl;
    }

    /** POSTs a body to {@code /chat/completions}. The model names the deployment on Azure. */
    public JsonNode chatCompletions(String model, ObjectNode body, CancellationToken cancellationToken) {
        return post(url("chat/completions", model), body, cancellationToken);
    }

    /** POSTs a body to {@code /responses}. */
    public JsonNode responses(ObjectNode body, CancellationToken cancellationToken) {
        return post(url("responses", null), body, cancellationToken);
    }

    /** POSTs a body to {@code /embeddings}. The model names the deployment on Azure. */
    public JsonNode embeddings(String model, ObjectNode body, CancellationToken cancellationToken) {
        return post(url("embeddings", model), body, cancellationToken);
    }

    private URI url(String path, String deployment) {
        switch (style) {
            case AZURE_DEPLOYMENTS:
                String version = "?api-version=" + URLEncoder.encode(apiVersion, StandardCharsets.UTF_8);
                if (deployment == null) {
                    return URI.create(baseUrl + "/openai/" + path + version);
                }
                return URI.create(baseUrl + "/openai/deployments/"
                        + URLEncoder.encode(deployment, StandardCharsets.UTF_8).replace("+", "%20") + "/" + path
                        + version);
            case AZURE_V1:
                return URI.create(baseUrl + "/openai/v1/" + path);
            default:
                return URI.create(baseUrl + "/" + path);
        }
    }

    private JsonNode post(URI uri, ObjectNode body, CancellationToken cancellationToken) {
        Objects.requireNonNull(body, "body");
        CancellationToken token = CancellationToken.orNone(cancellationToken);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Content-Type", "application/json");
        headers.put("Accept", "application/json");
        if (style == Style.OPENAI) {
            headers.put("Authorization", "Bearer " + apiKey);
        } else {
            headers.put("api-key", apiKey);
        }
        headers.putAll(extraHeaders);
        HttpTransport.Request request = new HttpTransport.Request("POST", uri, headers, body.toString());
        for (int attempt = 0; ; attempt++) {
            token.throwIfCancellationRequested();
            HttpTransport.Response response;
            try {
                response = transport.send(request, token);
            } catch (IOException e) {
                if (attempt < maxRetries) {
                    LLMClient.sleep(backoff(attempt, null), token);
                    continue;
                }
                throw new ApiConnectionException("Connection error: " + e.getMessage(), e);
            }
            int status = response.getStatusCode();
            if (status >= 200 && status < 300) {
                try {
                    JsonNode node = MAPPER.readTree(response.getBody());
                    if (node == null || node.isMissingNode()) {
                        throw new ApiStatusException(status, "The API returned an empty body.", response.getBody());
                    }
                    return node;
                } catch (JsonProcessingException e) {
                    throw new ApiStatusException(status, "The API returned a body that is not JSON.",
                            response.getBody());
                }
            }
            if (attempt < maxRetries && isRetryableStatus(status)) {
                LLMClient.sleep(backoff(attempt, response), token);
                continue;
            }
            throw new ApiStatusException(status, describeError(status, response.getBody()), response.getBody());
        }
    }

    private static boolean isRetryableStatus(int status) {
        return status == 408 || status == 429 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    private static Duration backoff(int attempt, HttpTransport.Response response) {
        if (response != null) {
            String retryAfterMs = response.header("retry-after-ms");
            String retryAfter = response.header("retry-after");
            try {
                if (retryAfterMs != null) {
                    long ms = (long) Double.parseDouble(retryAfterMs.trim());
                    if (ms >= 0 && ms <= 60_000) {
                        return Duration.ofMillis(ms);
                    }
                } else if (retryAfter != null) {
                    long seconds = (long) Double.parseDouble(retryAfter.trim());
                    if (seconds >= 0 && seconds <= 60) {
                        return Duration.ofSeconds(seconds);
                    }
                }
            } catch (NumberFormatException e) {
                // An HTTP date or garbage: use the exponential delay.
            }
        }
        double seconds = Math.min(0.8 * Math.pow(2, attempt), 8.0);
        double jitter = 1 - 0.25 * ThreadLocalRandom.current().nextDouble();
        return Duration.ofMillis((long) (seconds * jitter * 1000));
    }

    private static String describeError(int status, String body) {
        String detail = null;
        try {
            JsonNode node = MAPPER.readTree(body);
            JsonNode error = node == null ? null : node.get("error");
            if (error != null && error.isObject() && error.path("message").isTextual()) {
                detail = error.path("message").textValue();
                if (error.path("type").isTextual()) {
                    detail = error.path("type").textValue() + ": " + detail;
                }
            }
        } catch (JsonProcessingException e) {
            // Not JSON: fall back to the raw text.
        }
        if (detail == null && body != null && !body.isEmpty()) {
            detail = body.length() > 500 ? body.substring(0, 500) + "..." : body;
        }
        return "HTTP " + status + (detail == null ? "" : " (" + detail + ")");
    }

    private static String trimTrailingSlash(String url) {
        String result = url;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** Builds an {@link OpenAIApi}. */
    public static final class Builder {
        private Style style = Style.OPENAI;
        private String apiKey;
        private String baseUrl;
        private String apiVersion = DEFAULT_AZURE_API_VERSION;
        private HttpTransport transport;
        private int maxRetries = DEFAULT_MAX_RETRIES;
        private final Map<String, String> headers = new LinkedHashMap<>();

        private Builder() {
        }

        /** The API key; falls back to {@code OPENAI_API_KEY}. */
        public Builder apiKey(String value) {
            this.apiKey = value;
            return this;
        }

        /** The base URL, such as {@code http://localhost:11434/v1}; falls back to {@code OPENAI_BASE_URL}. */
        public Builder baseUrl(String value) {
            this.baseUrl = value;
            return this;
        }

        /**
         * Targets an Azure OpenAI resource with deployment URLs and an {@code api-key} header.
         *
         * @param endpoint the resource endpoint, such as {@code https://my-resource.openai.azure.com}
         * @param apiVersion the API version; {@code null} uses {@link #DEFAULT_AZURE_API_VERSION}
         */
        public Builder azure(String endpoint, String apiVersion) {
            this.style = Style.AZURE_DEPLOYMENTS;
            this.baseUrl = Objects.requireNonNull(endpoint, "endpoint");
            this.apiVersion = apiVersion != null ? apiVersion : DEFAULT_AZURE_API_VERSION;
            return this;
        }

        /**
         * Targets an Azure OpenAI resource's v1 endpoint ({@code {endpoint}/openai/v1}) with an {@code api-key}
         * header.
         */
        public Builder azureV1(String endpoint) {
            this.style = Style.AZURE_V1;
            this.baseUrl = Objects.requireNonNull(endpoint, "endpoint");
            return this;
        }

        /** The transport; defaults to a {@link JdkHttpTransport}. */
        public Builder transport(HttpTransport value) {
            this.transport = value;
            return this;
        }

        /** Retries of failed requests; 0 turns them off. */
        public Builder maxRetries(int value) {
            if (value < 0) {
                throw new IllegalArgumentException("maxRetries must not be negative");
            }
            this.maxRetries = value;
            return this;
        }

        /** An extra header sent with every request, such as {@code OpenAI-Organization}. */
        public Builder header(String name, String value) {
            headers.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, "value"));
            return this;
        }

        /**
         * Builds the client.
         *
         * @throws IllegalStateException there is no API key
         */
        public OpenAIApi build() {
            String key = emptyToNull(apiKey);
            if (key == null && style == Style.OPENAI) {
                key = emptyToNull(System.getenv(API_KEY_ENVIRONMENT_VARIABLE));
            }
            if (key == null) {
                throw new IllegalStateException("The api_key client option must be set either by passing an API key "
                        + "to the client or by setting the OPENAI_API_KEY environment variable");
            }
            String url = emptyToNull(baseUrl);
            if (url == null && style == Style.OPENAI) {
                url = emptyToNull(System.getenv(BASE_URL_ENVIRONMENT_VARIABLE));
            }
            if (url == null) {
                url = DEFAULT_BASE_URL;
            }
            return new OpenAIApi(this, style, url, key);
        }
    }
}
