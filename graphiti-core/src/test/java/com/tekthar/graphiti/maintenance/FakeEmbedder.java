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

/** A deterministic bag-of-words embedder: each word adds 1 to one of 64 dimensions; unit length. */
public final class FakeEmbedder extends EmbedderClient {
    private static final Pattern WORD = Pattern.compile("\\w+", Pattern.UNICODE_CHARACTER_CLASS);
    public int batchCalls;
    public int createCalls;
    public final List<List<String>> batches = Collections.synchronizedList(new ArrayList<>());

    public static float[] textVector(String text) {
        float[] v = new float[64];
        Matcher m = WORD.matcher(text.toLowerCase(java.util.Locale.ROOT));
        while (m.find()) {
            int hash = (int) 2166136261L;
            String token = m.group();
            for (int i = 0; i < token.length(); i++) {
                hash = (hash ^ token.charAt(i)) * 16777619;
            }
            v[Integer.remainderUnsigned(hash, 64)] += 1;
        }
        float sum = 0;
        for (float x : v) {
            sum += x * x;
        }
        float norm = (float) Math.sqrt(sum);
        if (norm == 0) {
            norm = 1;
        }
        for (int i = 0; i < v.length; i++) {
            v[i] = v[i] / norm;
        }
        return v;
    }

    @Override
    public synchronized float[] create(String inputData, CancellationToken cancellationToken) {
        createCalls++;
        return textVector(inputData);
    }

    @Override
    public synchronized List<float[]> createBatch(List<String> inputDataList, CancellationToken cancellationToken) {
        batchCalls++;
        batches.add(new ArrayList<>(inputDataList));
        List<float[]> result = new ArrayList<>();
        for (String s : inputDataList) {
            result.add(textVector(s));
        }
        return result;
    }
}
