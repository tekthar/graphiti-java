// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/cross_encoder/openai_reranker_client.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.crossencoder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.llm.ApiStatusException;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.OpenAIApi;
import com.tekthar.graphiti.llm.OpenAIClient;
import com.tekthar.graphiti.llm.ProviderLog;
import com.tekthar.graphiti.llm.RateLimitException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reranks passages with OpenAI: one boolean "is this passage relevant?" call per passage, run concurrently, scored by
 * the log-probability of the answer. Needs a model that supports {@code logprobs}, {@code logit_bias} and
 * {@code max_tokens}, which rules out reasoning models.
 */
public class OpenAIRerankerClient extends CrossEncoderClient {
    /** The default model. gpt-6-luna rejects {@code max_tokens} and {@code logit_bias}, so the reranker uses a
     * non-reasoning model. */
    public static final String DEFAULT_MODEL = "gpt-4.1-mini";

    private static final String INDENT = "                           ";

    private final LLMConfig config;
    private final OpenAIApi client;
    private volatile int maxConcurrency = RerankConcurrency.DEFAULT_LIMIT;
    private volatile Logger logger = LoggerFactory.getLogger(OpenAIRerankerClient.class);

    /** A reranker with default settings; the API key comes from {@code OPENAI_API_KEY}. */
    public OpenAIRerankerClient() {
        this(null, (OpenAIApi) null);
    }

    /**
     * Creates the reranker.
     *
     * @param config the settings: API key, base URL and model; {@code null} means defaults
     * @param client an API client to use instead of creating one from {@code config}; may be {@code null}
     */
    public OpenAIRerankerClient(LLMConfig config, OpenAIApi client) {
        this.config = config != null ? config : new LLMConfig();
        this.client = client != null ? client : OpenAIApi.create(this.config.getApiKey(), this.config.getBaseUrl());
    }

    /**
     * Creates the reranker, sharing an {@link OpenAIClient}'s API client.
     *
     * @param config the settings: the model; {@code null} means defaults
     * @param client the LLM client whose API client to use
     */
    public OpenAIRerankerClient(LLMConfig config, OpenAIClient client) {
        Objects.requireNonNull(client, "client");
        this.config = config != null ? config : new LLMConfig();
        this.client = client.getClient();
    }

    /** The settings. */
    public LLMConfig getConfig() {
        return config;
    }

    /** The API client the requests go through. */
    public OpenAIApi getClient() {
        return client;
    }

    /** How many passages are scored at once. */
    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public void setMaxConcurrency(int maxConcurrency) {
        this.maxConcurrency = maxConcurrency;
    }

    /** Where errors are logged. */
    public void setLogger(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    @Override
    public List<RankedPassage> rank(String query, List<String> passages, CancellationToken cancellationToken) {
        Objects.requireNonNull(passages, "passages");
        String model = config.getModel() != null ? config.getModel() : DEFAULT_MODEL;
        try {
            List<JsonNode> responses = RerankConcurrency.gather(passages, maxConcurrency,
                    (passage, token) -> client.chatCompletions(model, buildRequest(model, query, passage), token),
                    cancellationToken);

            List<Double> scores = new ArrayList<>();
            for (JsonNode response : responses) {
                List<JsonNode> topLogprobs = topLogprobs(response);
                if (topLogprobs.isEmpty()) {
                    continue;
                }
                JsonNode top = topLogprobs.get(0);
                String token = top.path("token").asText("");
                double normLogprob = Math.exp(top.path("logprob").asDouble());
                String firstWord = token.strip().split(" ", -1)[0];
                scores.add(firstWord.toLowerCase(Locale.ROOT).equals("true") ? normLogprob : 1 - normLogprob);
            }

            if (scores.size() != passages.size()) {
                throw new IllegalStateException(
                        "Got " + scores.size() + " relevance scores for " + passages.size() + " passages.");
            }

            List<RankedPassage> ranked = new ArrayList<>(passages.size());
            for (int i = 0; i < passages.size(); i++) {
                ranked.add(new RankedPassage(passages.get(i), scores.get(i)));
            }
            ranked.sort(Comparator.comparingDouble(RankedPassage::getScore).reversed());
            return ranked;
        } catch (CancellationException e) {
            throw e;
        } catch (ApiStatusException e) {
            if (e.getStatusCode() == 429) {
                throw new RateLimitException(RateLimitException.DEFAULT_MESSAGE, e);
            }
            ProviderLog.generationError(logger, e);
            throw e;
        } catch (RuntimeException e) {
            ProviderLog.generationError(logger, e);
            throw e;
        }
    }

    /** The chat completion request for one passage. */
    static ObjectNode buildRequest(String model, String query, String passage) {
        ObjectNode body = JsonNodeFactory.instance.objectNode();
        body.put("model", model);
        ArrayNode messages = body.putArray("messages");
        ObjectNode system = messages.addObject();
        system.put("role", "system");
        system.put("content", "You are an expert tasked with determining whether the passage is relevant to the query");
        ObjectNode user = messages.addObject();
        user.put("role", "user");
        user.put("content", "\n"
                + INDENT + "Respond with \"True\" if PASSAGE is relevant to QUERY and \"False\" otherwise.\n"
                + INDENT + "<PASSAGE>\n"
                + INDENT + passage + "\n"
                + INDENT + "</PASSAGE>\n"
                + INDENT + "<QUERY>\n"
                + INDENT + query + "\n"
                + INDENT + "</QUERY>\n"
                + INDENT);
        body.put("temperature", 0);
        body.put("max_tokens", 1);
        ObjectNode logitBias = body.putObject("logit_bias");
        logitBias.put("6432", 1);
        logitBias.put("7983", 1);
        body.put("logprobs", true);
        body.put("top_logprobs", 2);
        return body;
    }

    private static List<JsonNode> topLogprobs(JsonNode response) {
        List<JsonNode> result = new ArrayList<>();
        JsonNode choices = response.path("choices");
        if (!choices.isArray() || choices.size() == 0) {
            return result;
        }
        JsonNode logprobs = choices.get(0).path("logprobs");
        if (!logprobs.isObject()) {
            return result;
        }
        JsonNode content = logprobs.path("content");
        if (!content.isArray() || content.size() == 0) {
            return result;
        }
        JsonNode top = content.get(0).path("top_logprobs");
        if (!top.isArray()) {
            return result;
        }
        top.forEach(result::add);
        return result;
    }
}
