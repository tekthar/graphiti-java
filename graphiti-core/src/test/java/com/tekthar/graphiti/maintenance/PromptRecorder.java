// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/MaintenanceFakes.cs.

package com.tekthar.graphiti.maintenance;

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
import com.tekthar.graphiti.llm.LLMConfig;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicEdge;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.ChatPromptBuilder;
import com.tekthar.graphiti.prompts.PromptLibrary;
import java.lang.reflect.Proxy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.Marker;
import org.slf4j.helpers.MessageFormatter;

/** Records the context of every prompt built. */
final class PromptRecorder {
    final List<Map.Entry<String, Map<String, Object>>> built = Collections.synchronizedList(new ArrayList<>());

    PromptLibrary library() {
        Map<String, ChatPromptBuilder> overrides = new LinkedHashMap<>();
        for (String name : PromptLibrary.BUILTIN_SPECS.keySet()) {
            ChatPromptBuilder builder = PromptLibrary.getDefaultBuilder(name);
            overrides.put(name, context -> {
                built.add(new java.util.AbstractMap.SimpleImmutableEntry<>(name, context));
                return builder.build(context);
            });
        }
        return PromptLibrary.create(overrides);
    }

    Map<String, Object> last(String name) {
        synchronized (built) {
            for (int i = built.size() - 1; i >= 0; i--) {
                if (built.get(i).getKey().equals(name)) {
                    return built.get(i).getValue();
                }
            }
        }
        throw new AssertionError("No prompt " + name + " was built.");
    }
}
