// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Maintenance/EdgeDedupScenarioTests.cs.

package com.tekthar.graphiti.maintenance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.CancellationToken;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodeType;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.prompts.Message;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class EdgeDedupScenarioTest {
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 6, 10, 0, 0, 0, 0, ZoneOffset.UTC);
    private static final Pattern WORD = Pattern.compile("\\w+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern FACT_ENTRY = Pattern.compile("'idx': (\\d+), 'fact': '([^']*)'");

    private static final class Scenario {
        final List<EntityEdge> graph;
        final String source;
        final String target;
        final String fact;
        final List<String> nodes;

        Scenario(List<EntityEdge> graph, String source, String target, String fact, List<String> nodes) {
            this.graph = graph;
            this.source = source;
            this.target = target;
            this.fact = fact;
            this.nodes = nodes;
        }
    }

    private static final class Report {
        List<String> searches;
        List<String> existingFacts;
        List<String> invalidationCandidates;
        boolean llmCalled;
        String resolvedUuid;
        String extractedUuid;
        boolean mergedCrossEndpoint;
        int invalidated;
    }

    private static EntityEdge makeEdge(String uuid, String source, String target, String fact) {
        EntityEdge edge = new EntityEdge("g1", source, target, NOW.minusDays(1), "RELATES_TO", fact);
        edge.setUuid(uuid);
        edge.setEpisodes(new ArrayList<>(Collections.singletonList("old_episode")));
        edge.setValidAt(NOW.minusDays(1));
        edge.setFactEmbedding(FakeEmbedder.textVector(fact));
        return edge;
    }

    private static Set<String> tokens(String text) {
        Set<String> result = new HashSet<>();
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            result.add(m.group());
        }
        return result;
    }

    private static double jaccard(String a, String b) {
        Set<String> ta = tokens(a);
        Set<String> tb = tokens(b);
        Set<String> union = new HashSet<>(ta);
        union.addAll(tb);
        Set<String> intersection = new HashSet<>(ta);
        intersection.retainAll(tb);
        return (double) intersection.size() / (union.isEmpty() ? 1 : union.size());
    }

    private static Map<Integer, String> parseList(String message, String tag) {
        Matcher section = Pattern.compile("<" + tag + ">\\s*(\\[.*?\\])\\s*</" + tag + ">", Pattern.DOTALL)
                .matcher(message);
        Map<Integer, String> result = new LinkedHashMap<>();
        if (!section.find()) {
            return result;
        }
        Matcher m = FACT_ENTRY.matcher(section.group(1));
        while (m.find()) {
            result.put(Integer.parseInt(m.group(1)), m.group(2));
        }
        return result;
    }

    private static Report run(Scenario scenario) {
        EdgeTestData.Setup s = EdgeTestData.clients();
        for (String uuid : scenario.nodes) {
            EntityNode stored = EdgeTestData.node(uuid, uuid);
            stored.setGroupId("g1");
            s.driver.entityNodeOps().save(stored);
        }
        for (EntityEdge edge : scenario.graph) {
            s.driver.entityEdgeOps().save(edge);
        }
        Report report = new Report();
        s.llm.on(com.tekthar.graphiti.prompts.PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, call -> {
            report.llmCalled = true;
            List<Message> messages = call.messages;
            String body = messages.get(messages.size() - 1).getContent();
            Map<Integer, String> existing = parseList(body, "EXISTING FACTS");
            Map<Integer, String> invalidation = parseList(body, "FACT INVALIDATION CANDIDATES");
            Matcher newFactMatch = Pattern.compile("<NEW FACT>\\s*(.*?)\\s*</NEW FACT>", Pattern.DOTALL).matcher(body);
            String newFact = newFactMatch.find() ? newFactMatch.group(1) : scenario.fact;
            report.existingFacts = new ArrayList<>(existing.values());
            report.invalidationCandidates = new ArrayList<>(invalidation.values());
            List<Integer> duplicates = new ArrayList<>();
            for (Map.Entry<Integer, String> e : existing.entrySet()) {
                if (jaccard(e.getValue(), newFact) >= 0.8) {
                    duplicates.add(e.getKey());
                }
            }
            List<Integer> contradicted = new ArrayList<>();
            Map<Integer, String> all = new LinkedHashMap<>(existing);
            all.putAll(invalidation);
            for (Map.Entry<Integer, String> e : all.entrySet()) {
                double j = jaccard(e.getValue(), newFact);
                if (j >= 0.4 && j < 0.8) {
                    contradicted.add(e.getKey());
                }
            }
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("duplicate_facts", duplicates);
            response.put("contradicted_facts", contradicted);
            return response;
        });

        EntityEdge extracted = new EntityEdge("g1", scenario.source, scenario.target, NOW, "RELATES_TO",
                scenario.fact);
        extracted.setValidAt(NOW); // so timestamp extraction skips its LLM call
        EpisodicNode episode = new EpisodicNode("ep", "g1", EpisodeType.MESSAGE, "", "", NOW);
        episode.setUuid("ep1");
        List<EntityNode> nodes = new ArrayList<>();
        for (String u : scenario.nodes) {
            nodes.add(EdgeTestData.node(u, u));
        }
        for (EntityNode n : nodes) {
            n.setGroupId("g1");
        }

        EdgeOperations.ResolvedEdges result = EdgeOperations.resolveExtractedEdges(s.clients,
                new ArrayList<>(Collections.singletonList(extracted)), episode, nodes, EdgeTestData.NO_TYPES,
                EdgeTestData.EMPTY_MAP, null, false, null, CancellationToken.NONE);

        report.searches = new ArrayList<>();
        for (SearchFilters f : s.driver.searchFiltersUsed()) {
            report.searches.add(f.getEdgeSourceNodeUuids() != null || f.getEdgeTargetNodeUuids() != null
                    ? "pair-filtered" : f.getEdgeUuids() != null ? "filtered" : "graph-wide");
        }
        EntityEdge resolved = result.getResolvedEdges().get(0);
        report.resolvedUuid = resolved.getUuid();
        report.extractedUuid = extracted.getUuid();
        report.mergedCrossEndpoint = !(resolved.getSourceNodeUuid().equals(scenario.source)
                && resolved.getTargetNodeUuid().equals(scenario.target));
        report.invalidated = result.getInvalidatedEdges().size();
        return report;
    }

    @Test
    void crossEndpointIdenticalTextIsNotMerged() {
        Report report = run(new Scenario(Collections.singletonList(makeEdge("E1", "dan_jones", "yoga",
                "Dan likes yoga")), "dan_smith", "yoga", "Dan likes yoga",
                Arrays.asList("dan_jones", "dan_smith", "yoga")));

        assertEquals(Arrays.asList("pair-filtered", "graph-wide"), report.searches);
        assertTrue(report.existingFacts.isEmpty());
        assertFalse(report.mergedCrossEndpoint);
        assertEquals(report.extractedUuid, report.resolvedUuid);
        // The similar fact still reaches the LLM, properly labelled.
        assertEquals(Collections.singletonList("Dan likes yoga"), report.invalidationCandidates);
    }

    @Test
    void samePairDuplicateFastPathOneSearch() {
        Report report = run(new Scenario(Collections.singletonList(makeEdge("E2", "user", "yoga", "User likes yoga")),
                "user", "yoga", "  user LIKES yoga ", Arrays.asList("user", "yoga")));

        assertEquals("E2", report.resolvedUuid);
        assertFalse(report.llmCalled);
        assertEquals(Arrays.asList("pair-filtered", "graph-wide"), report.searches);
    }

    @Test
    void reverseDirectionDuplicateIsCaught() {
        Report report = run(new Scenario(Collections.singletonList(makeEdge("E3", "bob", "alice",
                "Alice manages Bob")), "alice", "bob", "Alice manages Bob", Arrays.asList("alice", "bob")));

        assertEquals("E3", report.resolvedUuid);
        assertEquals(Arrays.asList("pair-filtered", "graph-wide"), report.searches);
    }

    @Test
    void contradictionOnNewPairReachesInvalidationList() {
        Report report = run(new Scenario(Collections.singletonList(makeEdge("E4", "alice", "acme",
                "Alice works at Acme")), "alice", "betacorp", "Alice works at BetaCorp",
                Arrays.asList("alice", "acme", "betacorp")));

        assertEquals(Collections.singletonList("Alice works at Acme"), report.invalidationCandidates);
        assertTrue(report.existingFacts.isEmpty());
        assertEquals(1, report.invalidated);
        assertFalse(report.mergedCrossEndpoint);
    }
}
