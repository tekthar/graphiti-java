// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/EdgeTestFakes.cs.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.GraphitiClients;
import com.tekthar.graphiti.driver.CommunityEdgeOperations;
import com.tekthar.graphiti.driver.CommunityNodeOperations;
import com.tekthar.graphiti.driver.EntityEdgeOperations;
import com.tekthar.graphiti.driver.EntityNodeOperations;
import com.tekthar.graphiti.driver.EpisodeNodeOperations;
import com.tekthar.graphiti.driver.EpisodicEdgeOperations;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.GraphMaintenanceOperations;
import com.tekthar.graphiti.driver.HasEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.NextEpisodeEdgeOperations;
import com.tekthar.graphiti.driver.SagaNodeOperations;
import com.tekthar.graphiti.driver.SearchOperations;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.embedder.EmbedderClient;
import com.tekthar.graphiti.llm.GenerateOptions;
import com.tekthar.graphiti.llm.LLMClient;
import com.tekthar.graphiti.llm.LLMClientResponse;
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.llm.ModelSize;
import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An LLM client that answers each prompt name with canned JSON and records every call. */
public final class FakeLlmClient extends LLMClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final Map<String, Function<LlmCall, Object>> handlers = new LinkedHashMap<>();
    public final List<LlmCall> calls = Collections.synchronizedList(new ArrayList<>());

    public FakeLlmClient() {
        this(LLMConfig.DEFAULT_MAX_TOKENS);
    }

    public FakeLlmClient(int maxTokens) {
        super(LLMConfig.builder().maxTokens(maxTokens).build());
    }

    public List<LlmCall> callsFor(String promptName) {
        List<LlmCall> result = new ArrayList<>();
        synchronized (calls) {
            for (LlmCall c : calls) {
                if (c.promptName.equals(promptName)) {
                    result.add(c);
                }
            }
        }
        return result;
    }

    /** Answers {@code promptName} with the JSON text {@code json}. */
    public FakeLlmClient respond(String promptName, String json) {
        return on(promptName, call -> json);
    }

    /** Answers with the handler's result: JSON text, a JsonNode, or an object serialised to JSON. */
    public synchronized FakeLlmClient on(String promptName, Function<LlmCall, Object> handler) {
        handlers.put(promptName, handler);
        return this;
    }

    @Override
    public JsonNode generateResponse(List<Message> messages, Class<?> responseModel, GenerateOptions options,
            CancellationToken cancellationToken) {
        LlmCall call = new LlmCall(options.getPromptName() == null ? "" : options.getPromptName(),
                new ArrayList<>(messages), responseModel, options.getModelSize(), options.getGroupId(),
                options.getMaxTokens(), options.isAttributeExtraction());
        calls.add(call);
        Function<LlmCall, Object> handler;
        synchronized (this) {
            handler = handlers.get(call.promptName);
        }
        if (handler == null) {
            throw new IllegalStateException("No canned response for " + call.promptName + ".");
        }
        Object response = handler.apply(call);
        if (response instanceof JsonNode) {
            return (JsonNode) response;
        }
        if (response instanceof String) {
            try {
                return MAPPER.readTree((String) response);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException(e);
            }
        }
        return MAPPER.valueToTree(response);
    }

    @Override
    protected LLMClientResponse generateResponseCore(List<Message> messages, Class<?> responseModel, int maxTokens,
            ModelSize modelSize, String model, CancellationToken cancellationToken) {
        throw new UnsupportedOperationException();
    }
}
