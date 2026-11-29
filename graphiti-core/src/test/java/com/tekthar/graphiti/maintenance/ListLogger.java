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

/** A logger that keeps formatted messages. */
final class ListLogger {
    /** One log entry. */
    static final class Entry {
        final String level;
        final String message;

        Entry(String level, String message) {
            this.level = level;
            this.message = message;
        }

        @Override
        public String toString() {
            return level + " " + message;
        }
    }

    final List<Entry> entries = Collections.synchronizedList(new ArrayList<>());
    final Logger logger = (Logger) Proxy.newProxyInstance(Logger.class.getClassLoader(), new Class<?>[] {Logger.class},
            (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("getName")) {
                    return "list";
                }
                if (name.startsWith("is")) {
                    return true;
                }
                if (name.equals("toString")) {
                    return "ListLogger";
                }
                if (name.equals("hashCode")) {
                    return System.identityHashCode(proxy);
                }
                if (name.equals("equals")) {
                    return proxy == args[0];
                }
                List<Object> list = new ArrayList<>(Arrays.asList(args == null ? new Object[0] : args));
                if (!list.isEmpty() && list.get(0) instanceof Marker) {
                    list.remove(0);
                }
                String format = (String) list.remove(0);
                Object[] arguments;
                if (list.size() == 1 && list.get(0) instanceof Object[]) {
                    arguments = (Object[]) list.get(0);
                } else {
                    arguments = list.toArray();
                }
                String message = MessageFormatter.arrayFormat(format, arguments).getMessage();
                entries.add(new Entry(name.toUpperCase(java.util.Locale.ROOT), message));
                return null;
            });

    boolean any(String level, String contains) {
        synchronized (entries) {
            for (Entry e : entries) {
                if ((level == null || e.level.equals(level)) && e.message.contains(contains)) {
                    return true;
                }
            }
        }
        return false;
    }

    List<Entry> matching(String contains) {
        List<Entry> result = new ArrayList<>();
        synchronized (entries) {
            for (Entry e : entries) {
                if (e.message.contains(contains)) {
                    result.add(e);
                }
            }
        }
        return result;
    }
}
