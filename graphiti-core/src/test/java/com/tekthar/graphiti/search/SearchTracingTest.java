// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/search/test_search_tracing.py (Graphiti v0.31.2), by way of graphiti-net: upstream injects a
// tracer object; graphiti-java installs a recording Tracer in GraphitiTelemetry. graphiti-net also checks span
// parentage, which the dependency-free Tracer does not model.

package com.tekthar.graphiti.search;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.SearchRerankerException;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.search.SearchFakes.FakeEmbedder;
import com.tekthar.graphiti.telemetry.GraphitiTelemetry;
import com.tekthar.graphiti.telemetry.Span;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SearchTracingTest {
    private final List<RecordedSpan> spans = Collections.synchronizedList(new ArrayList<>());

    @BeforeEach
    void installTracer() {
        GraphitiTelemetry.setTracer((sourceName, name) -> new RecordedSpan(sourceName, name));
    }

    @AfterEach
    void removeTracer() {
        GraphitiTelemetry.setTracer(null);
    }

    private List<RecordedSpan> searchSpans() {
        synchronized (spans) {
            return spans.stream().filter(s -> s.sourceName.equals(SearchTracing.SOURCE_NAME))
                    .collect(Collectors.toList());
        }
    }

    private RecordedSpan single(String name) {
        List<RecordedSpan> found = searchSpans().stream().filter(s -> s.name.equals(name))
                .collect(Collectors.toList());
        assertEquals(1, found.size(), name);
        return found.get(0);
    }

    @Test
    void searchEmitsTraceSpansForEdgeSimilarity() {
        FakeGraphDriver driver = new FakeGraphDriver();

        SearchResults results = SearchEngine.search(driver, new FakeEmbedder(0.1f, 0.2f, 0.3f), null,
                "where is the edge", null,
                SearchConfig.builder().edgeConfig(EdgeSearchConfig.of(EdgeSearchMethod.COSINE_SIMILARITY)).build(),
                SearchFilters.NONE);

        assertTrue(results.getEdges().isEmpty());
        assertTrue(results.getNodes().isEmpty());
        assertTrue(results.getEpisodes().isEmpty());
        assertTrue(results.getCommunities().isEmpty());

        List<String> names = searchSpans().stream().map(s -> s.name).collect(Collectors.toList());
        assertTrue(names.contains("search.embed_query_vector"));
        assertTrue(names.contains("search.execute_scopes"));
        assertTrue(names.contains("search.edge_search"));
        assertTrue(names.contains("search.edge_search.execute_methods"));
        assertTrue(names.contains("search.edge_search.rerank"));

        RecordedSpan executeScopes = single("search.execute_scopes");
        assertEquals(true, executeScopes.attributes.get("scope.edges"));
        assertEquals(0, executeScopes.attributes.get("result.edges"));
        assertEquals("ok", executeScopes.status);
        assertTrue(executeScopes.closed);

        RecordedSpan embed = single("search.embed_query_vector");
        assertEquals("where is the edge".length(), embed.attributes.get("query.length"));
        assertEquals(3, embed.attributes.get("query_vector.dimension"));

        RecordedSpan edgeSearch = single("search.edge_search");
        assertEquals("reciprocal_rank_fusion", edgeSearch.attributes.get("reranker"));
        assertArrayEquals(new String[] {"cosine_similarity"}, (String[]) edgeSearch.attributes.get("search_methods"));
    }

    @Test
    void searchWorksWithoutATracer() {
        // The equivalent of upstream's no-op tracer: nothing is installed by default, and search must not depend on it.
        GraphitiTelemetry.setTracer(null);

        ScoredResults<EntityEdge> result = SearchEngine.edgeSearch(new FakeGraphDriver(), null, "where is the edge",
                new float[] {0.1f, 0.2f, 0.3f}, null, EdgeSearchConfig.of(EdgeSearchMethod.COSINE_SIMILARITY),
                SearchFilters.NONE, SearchDefaults.DEFAULT_SEARCH_LIMIT);

        assertTrue(result.getItems().isEmpty());
        assertTrue(result.getScores().isEmpty());
        assertTrue(spans.isEmpty());
    }

    @Test
    void failingPhaseRecordsTheError() {
        assertThrows(SearchRerankerException.class, () -> SearchEngine.edgeSearch(new FakeGraphDriver(), null, "q",
                new float[] {0.1f}, null,
                EdgeSearchConfig.builder().searchMethods(EdgeSearchMethod.BM25).reranker(EdgeReranker.NODE_DISTANCE)
                        .build(),
                SearchFilters.NONE, SearchDefaults.DEFAULT_SEARCH_LIMIT));

        RecordedSpan edgeSearch = single("search.edge_search");
        assertEquals("error", edgeSearch.status);
        assertEquals("No center node provided for Node Distance reranker", edgeSearch.statusDescription);
        assertTrue(edgeSearch.closed);
    }

    private final class RecordedSpan implements Span {
        final String sourceName;
        final String name;
        final Map<String, Object> attributes = new ConcurrentHashMap<>();
        volatile String status;
        volatile String statusDescription;
        volatile boolean closed;

        RecordedSpan(String sourceName, String name) {
            this.sourceName = sourceName;
            this.name = name;
            spans.add(this);
        }

        @Override
        public boolean isRecording() {
            return true;
        }

        @Override
        public Span setAttribute(String key, Object value) {
            attributes.put(key, value);
            return this;
        }

        @Override
        public void setOk() {
            status = "ok";
        }

        @Override
        public void setError(String description) {
            status = "error";
            statusDescription = description;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
