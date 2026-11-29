// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Driver.Tests/Conformance/GraphDriverConformanceTests.Filters.cs (no
// upstream counterpart).

package com.tekthar.graphiti.driver.conformance;

import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import com.tekthar.graphiti.search.ComparisonOperator;
import com.tekthar.graphiti.search.DateFilter;
import com.tekthar.graphiti.search.PropertyFilter;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Every {@link SearchFilters} field, through every search method that takes filters. Part of
 * {@link DriverConformanceSuite}. */
public abstract class FilterConformance extends SearchConformance {
    /**
     * A star of four facts around a hub, all containing the word "keyword" and sharing one embedding:
     * <ul>
     * <li>f1: Hub -LIKES-> X1, valid Jan 1, created Jan 1, weight 1, colour red</li>
     * <li>f2: Hub -LIKES-> X2, valid Jan 10 to Jan 20, created Jan 10, expired Jan 21, weight 5, colour blue</li>
     * <li>f3: X3 -KNOWS-> Hub, no valid time, created Jan 15, weight 10</li>
     * <li>f4: Hub -KNOWS-> X4, valid Jan 5 to Jan 6, created Jan 5, expired Jan 7, no attributes</li>
     * </ul>
     * Hub, X1 and X3 are Persons, X2 is a Place, X4 has no labels.
     */
    private FilterGraph saveFilterGraph() {
        FilterGraph g = new FilterGraph();
        g.group = newGroup();
        g.hub = entity(g.group, "Hub", n -> n.setLabels(List.of("Person")));
        g.x1 = entity(g.group, "X1", n -> n.setLabels(List.of("Person")));
        g.x2 = entity(g.group, "X2", n -> n.setLabels(List.of("Place")));
        g.x3 = entity(g.group, "X3", n -> n.setLabels(List.of("Person")));
        g.x4 = entity(g.group, "X4");
        save(g.hub, g.x1, g.x2, g.x3, g.x4);
        float[] embedding = vec(0, 0, 1);
        g.embedding = embedding;
        g.f1 = fact(g.group, g.hub, g.x1, "LIKES", "keyword one", e -> {
            e.setFactEmbedding(embedding);
            e.setCreatedAt(day(1));
            e.setValidAt(day(1));
            e.setAttributes(map("weight", 1L, "colour", "red"));
        });
        g.f2 = fact(g.group, g.hub, g.x2, "LIKES", "keyword two", e -> {
            e.setFactEmbedding(embedding);
            e.setCreatedAt(day(10));
            e.setValidAt(day(10));
            e.setInvalidAt(day(20));
            e.setExpiredAt(day(21));
            e.setAttributes(map("weight", 5L, "colour", "blue"));
        });
        g.f3 = fact(g.group, g.x3, g.hub, "KNOWS", "keyword three", e -> {
            e.setFactEmbedding(embedding);
            e.setCreatedAt(day(15));
            e.setAttributes(map("weight", 10L));
        });
        g.f4 = fact(g.group, g.hub, g.x4, "KNOWS", "keyword four", e -> {
            e.setFactEmbedding(embedding);
            e.setCreatedAt(day(5));
            e.setValidAt(day(5));
            e.setInvalidAt(day(6));
            e.setExpiredAt(day(7));
        });
        save(g.f1, g.f2, g.f3, g.f4);
        return g;
    }

    private static final class FilterGraph {
        String group;
        EntityNode hub;
        EntityNode x1;
        EntityNode x2;
        EntityNode x3;
        EntityNode x4;
        EntityEdge f1;
        EntityEdge f2;
        EntityEdge f3;
        EntityEdge f4;
        float[] embedding;
    }

    /**
     * Asserts full-text, similarity and breadth-first fact search (from the hub and X3, which between them start
     * every fact) all return exactly {@code expected} under {@code filters}.
     */
    private void assertEdgeFilter(FilterGraph g, SearchFilters filters, EntityEdge... expected) {
        List<EntityEdge> want = Arrays.asList(expected);
        List<String> groups = List.of(g.group);
        assertSameEdges(want, search().edgeFulltextSearch("keyword", filters, groups, 100));
        assertSameEdges(want, search().edgeSimilaritySearch(g.embedding, null, null, filters, groups, 100,
                MIN_SCORE));
        assertSameEdges(want, search().edgeBfsSearch(List.of(g.hub.getUuid(), g.x3.getUuid()), 1, filters, groups,
                100));
    }

    private static DateFilter on(ComparisonOperator op) {
        return new DateFilter(null, op);
    }

    private static DateFilter on(ComparisonOperator op, OffsetDateTime date) {
        return new DateFilter(date, op);
    }

    private static PropertyFilter property(String name, ComparisonOperator op) {
        return new PropertyFilter(name, null, op);
    }

    private static PropertyFilter property(String name, ComparisonOperator op, Object value) {
        return new PropertyFilter(name, value, op);
    }

    @SafeVarargs
    private static SearchFilters validAt(List<DateFilter>... groups) {
        return SearchFilters.builder().validAt(Arrays.asList(groups)).build();
    }

    private static SearchFilters where(PropertyFilter... filters) {
        return SearchFilters.builder().propertyFilters(Arrays.asList(filters)).build();
    }

    private static SearchFilters.Builder filters() {
        return SearchFilters.builder();
    }

    @Test
    public void noFilterReturnsEveryFact() {
        FilterGraph g = saveFilterGraph();
        assertEdgeFilter(g, SearchFilters.NONE, g.f1, g.f2, g.f3, g.f4);
        assertEdgeFilter(g, filters().build(), g.f1, g.f2, g.f3, g.f4);
    }

    @Test
    public void edgeTypesFilterFactsByName() {
        FilterGraph g = saveFilterGraph();
        assertEdgeFilter(g, filters().edgeTypes(List.of("LIKES")).build(), g.f1, g.f2);
        assertEdgeFilter(g, filters().edgeTypes(List.of("LIKES", "KNOWS")).build(), g.f1, g.f2, g.f3, g.f4);
        assertEdgeFilter(g, filters().edgeTypes(List.of("HATES")).build());
        assertEdgeFilter(g, filters().edgeTypes(List.of()).build());
    }

    @Test
    public void edgeUuidsAndEndpointsFilterFacts() {
        FilterGraph g = saveFilterGraph();
        assertEdgeFilter(g, filters().edgeUuids(List.of(g.f1.getUuid(), g.f3.getUuid())).build(), g.f1, g.f3);
        assertEdgeFilter(g, filters().edgeUuids(List.of()).build());
        assertEdgeFilter(g, filters().edgeSourceNodeUuids(List.of(g.x3.getUuid())).build(), g.f3);
        assertEdgeFilter(g, filters().edgeSourceNodeUuids(List.of(g.hub.getUuid())).build(), g.f1, g.f2, g.f4);
        assertEdgeFilter(g, filters().edgeTargetNodeUuids(List.of(g.x1.getUuid(), g.x2.getUuid())).build(),
                g.f1, g.f2);
        assertEdgeFilter(g, filters().edgeSourceNodeUuids(List.of(g.hub.getUuid()))
                .edgeTargetNodeUuids(List.of(g.x2.getUuid(), g.hub.getUuid())).build(), g.f2);
    }

    @Test
    public void nodeLabelsFilterFactsByBothEndpoints() {
        FilterGraph g = saveFilterGraph();
        assertEdgeFilter(g, filters().nodeLabels(List.of("Person")).build(), g.f1, g.f3);
        assertEdgeFilter(g, filters().nodeLabels(List.of("Person", "Place")).build(), g.f1, g.f2, g.f3);
        assertEdgeFilter(g, filters().nodeLabels(List.of("Place")).build());

        // Every entity has the implicit Entity label, as upstream.
        assertEdgeFilter(g, filters().nodeLabels(List.of("Entity")).build(), g.f1, g.f2, g.f3, g.f4);
    }

    @Test
    public void validAtFiltersCombineAndWithinGroupsAndOrAcrossThem() {
        FilterGraph g = saveFilterGraph();

        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.GREATER_THAN_EQUAL, day(5)))), g.f2, g.f4);
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.GREATER_THAN, day(5)))), g.f2);
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.LESS_THAN, day(5)))), g.f1);
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.LESS_THAN_EQUAL, day(5)))), g.f1, g.f4);
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.EQUALS, day(10)))), g.f2);
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.NOT_EQUALS, day(10)))), g.f1, g.f4);
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.IS_NULL))), g.f3);
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.IS_NOT_NULL))), g.f1, g.f2, g.f4);

        // AND within a group.
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.GREATER_THAN_EQUAL, day(2)),
                on(ComparisonOperator.LESS_THAN_EQUAL, day(9)))), g.f4);

        // OR across groups, each with its own values (upstream reuses the last group's values; see docs).
        assertEdgeFilter(g, validAt(
                List.of(on(ComparisonOperator.GREATER_THAN_EQUAL, day(2)), on(ComparisonOperator.LESS_THAN_EQUAL,
                        day(9))),
                List.of(on(ComparisonOperator.GREATER_THAN_EQUAL, day(10)), on(ComparisonOperator.LESS_THAN_EQUAL,
                        day(31)))),
                g.f2, g.f4);
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.LESS_THAN_EQUAL, day(1))),
                List.of(on(ComparisonOperator.IS_NULL))), g.f1, g.f3);

        // Offsets do not matter: the comparison is on the instant.
        assertEdgeFilter(g, validAt(List.of(on(ComparisonOperator.EQUALS,
                day(10).withOffsetSameInstant(ZoneOffset.ofHours(-8))))), g.f2);
    }

    @Test
    public void invalidAtCreatedAtAndExpiredAtFilterFacts() {
        FilterGraph g = saveFilterGraph();

        assertEdgeFilter(g, filters().invalidAt(List.of(List.of(on(ComparisonOperator.IS_NULL)))).build(),
                g.f1, g.f3);
        assertEdgeFilter(g, filters().invalidAt(List.of(List.of(on(ComparisonOperator.GREATER_THAN, day(10)))))
                .build(), g.f2);
        assertEdgeFilter(g, filters().invalidAt(List.of(List.of(on(ComparisonOperator.IS_NULL)),
                List.of(on(ComparisonOperator.LESS_THAN, day(10))))).build(), g.f1, g.f3, g.f4);

        assertEdgeFilter(g, filters().createdAt(List.of(List.of(on(ComparisonOperator.LESS_THAN, day(10)))))
                .build(), g.f1, g.f4);
        assertEdgeFilter(g, filters().createdAt(List.of(List.of(on(ComparisonOperator.GREATER_THAN, day(1)),
                on(ComparisonOperator.LESS_THAN_EQUAL, day(10))))).build(), g.f2, g.f4);
        assertEdgeFilter(g, filters().createdAt(List.of(List.of(on(ComparisonOperator.IS_NULL)))).build());

        assertEdgeFilter(g, filters().expiredAt(List.of(List.of(on(ComparisonOperator.IS_NOT_NULL)))).build(),
                g.f2, g.f4);
        assertEdgeFilter(g, filters().expiredAt(List.of(List.of(on(ComparisonOperator.IS_NULL)),
                List.of(on(ComparisonOperator.GREATER_THAN, day(20))))).build(), g.f1, g.f2, g.f3);
    }

    @Test
    public void dateFiltersOnDifferentFieldsAllApply() {
        FilterGraph g = saveFilterGraph();
        assertEdgeFilter(g, filters()
                .validAt(List.of(List.of(on(ComparisonOperator.IS_NOT_NULL))))
                .expiredAt(List.of(List.of(on(ComparisonOperator.IS_NULL)),
                        List.of(on(ComparisonOperator.GREATER_THAN, day(20)))))
                .edgeTypes(List.of("LIKES", "KNOWS"))
                .build(), g.f1, g.f2);
        assertEdgeFilter(g, filters().edgeTypes(List.of("LIKES"))
                .validAt(List.of(List.of(on(ComparisonOperator.GREATER_THAN_EQUAL, day(5))))).build(), g.f2);
    }

    @Test
    public void propertyFiltersCompareFactAttributes() {
        FilterGraph g = saveFilterGraph();

        assertEdgeFilter(g, where(property("weight", ComparisonOperator.GREATER_THAN, 1)), g.f2, g.f3);
        assertEdgeFilter(g, where(property("weight", ComparisonOperator.EQUALS, 5)), g.f2);
        assertEdgeFilter(g, where(property("weight", ComparisonOperator.GREATER_THAN_EQUAL, 5.0)), g.f2, g.f3);
        assertEdgeFilter(g, where(property("weight", ComparisonOperator.LESS_THAN, 5.5)), g.f1, g.f2);
        assertEdgeFilter(g, where(property("weight", ComparisonOperator.NOT_EQUALS, 5)), g.f1, g.f3);
        assertEdgeFilter(g, where(property("colour", ComparisonOperator.EQUALS, "red")), g.f1);
        assertEdgeFilter(g, where(property("colour", ComparisonOperator.NOT_EQUALS, "red")), g.f2);
        assertEdgeFilter(g, where(property("colour", ComparisonOperator.IS_NULL)), g.f3, g.f4);
        assertEdgeFilter(g, where(property("colour", ComparisonOperator.IS_NOT_NULL)), g.f1, g.f2);
        assertEdgeFilter(g, where(property("missing", ComparisonOperator.EQUALS, "x")));

        // Every property filter must hold.
        assertEdgeFilter(g, where(property("weight", ComparisonOperator.IS_NOT_NULL),
                property("weight", ComparisonOperator.LESS_THAN_EQUAL, 5)), g.f1, g.f2);
        assertEdgeFilter(g, where(property("weight", ComparisonOperator.GREATER_THAN, 1),
                property("colour", ComparisonOperator.EQUALS, "red")));
    }

    @Test
    public void edgeSimilarityEndpointsAndFiltersCombine() {
        FilterGraph g = saveFilterGraph();
        assertSameEdges(List.of(g.f1), search().edgeSimilaritySearch(g.embedding, g.hub.getUuid(), null,
                filters().nodeLabels(List.of("Person")).build(), List.of(g.group), LIMIT, MIN_SCORE));
    }

    // ---------------------------------------------------------------- entity filters

    private static final class NodeFilterGraph {
        String group;
        EntityNode ann;
        EntityNode paris;
        EntityNode bob;
        float[] embedding;
        EpisodicNode episode;
    }

    private NodeFilterGraph saveNodeFilterGraph() {
        NodeFilterGraph g = new NodeFilterGraph();
        g.group = newGroup();
        float[] embedding = vec(0, 1, 0);
        g.embedding = embedding;
        g.ann = entity(g.group, "Ann keyword", n -> {
            n.setLabels(List.of("Person"));
            n.setNameEmbedding(embedding);
            n.setAttributes(map("age", 30L, "city", "Oslo"));
        });
        g.paris = entity(g.group, "Paris keyword", n -> {
            n.setLabels(List.of("Place"));
            n.setNameEmbedding(embedding);
            n.setAttributes(map("age", 2000L));
        });
        g.bob = entity(g.group, "Bob keyword", n -> {
            n.setLabels(List.of("Person", "Employee"));
            n.setNameEmbedding(embedding);
        });
        save(g.ann, g.paris, g.bob);

        // An episode that mentions all three, as the BFS origin.
        g.episode = episode(g.group, "origin");
        save(g.episode);
        save(mention(g.group, g.episode, g.ann), mention(g.group, g.episode, g.paris),
                mention(g.group, g.episode, g.bob));
        return g;
    }

    private void assertNodeFilter(NodeFilterGraph g, SearchFilters filters, EntityNode... expected) {
        List<EntityNode> want = Arrays.asList(expected);
        List<String> groups = List.of(g.group);
        assertSameNodes(want, search().nodeFulltextSearch("keyword", filters, groups, 100));
        assertSameNodes(want, search().nodeSimilaritySearch(g.embedding, filters, groups, 100, MIN_SCORE));
        assertSameNodes(want, search().nodeBfsSearch(List.of(g.episode.getUuid()), filters, 1, groups, 100));
    }

    @Test
    public void entitySearchesApplyNodeLabelsAndPropertyFilters() {
        NodeFilterGraph g = saveNodeFilterGraph();

        assertNodeFilter(g, SearchFilters.NONE, g.ann, g.paris, g.bob);
        assertNodeFilter(g, filters().nodeLabels(List.of("Person")).build(), g.ann, g.bob);
        assertNodeFilter(g, filters().nodeLabels(List.of("Employee")).build(), g.bob);
        assertNodeFilter(g, filters().nodeLabels(List.of("Employee", "Place")).build(), g.paris, g.bob);
        assertNodeFilter(g, filters().nodeLabels(List.of("Entity")).build(), g.ann, g.paris, g.bob);
        assertNodeFilter(g, filters().nodeLabels(List.of("Organization")).build());

        assertNodeFilter(g, where(property("age", ComparisonOperator.LESS_THAN, 100)), g.ann);
        assertNodeFilter(g, where(property("age", ComparisonOperator.IS_NULL)), g.bob);
        assertNodeFilter(g, where(property("city", ComparisonOperator.EQUALS, "Oslo")), g.ann);
        assertNodeFilter(g, filters().nodeLabels(List.of("Person", "Place"))
                .propertyFilters(List.of(property("age", ComparisonOperator.GREATER_THAN_EQUAL, 30))).build(),
                g.ann, g.paris);
    }

    @Test
    public void entitySearchesIgnoreFactOnlyFilterFields() {
        NodeFilterGraph g = saveNodeFilterGraph();

        SearchFilters factOnly = filters()
                .edgeTypes(List.of("NOTHING"))
                .edgeUuids(List.of())
                .edgeSourceNodeUuids(List.of())
                .edgeTargetNodeUuids(List.of())
                .validAt(List.of(List.of(on(ComparisonOperator.IS_NOT_NULL))))
                .invalidAt(List.of(List.of(on(ComparisonOperator.IS_NOT_NULL))))
                .createdAt(List.of(List.of(on(ComparisonOperator.IS_NULL))))
                .expiredAt(List.of(List.of(on(ComparisonOperator.IS_NOT_NULL))))
                .build();
        assertNodeFilter(g, factOnly, g.ann, g.paris, g.bob);
    }

    @Test
    public void episodeFulltextSearchTakesButDoesNotApplyFilters() {
        String group = newGroup();
        EpisodicNode episode = episode(group, "e", "keyword content");
        save(episode);

        SearchFilters filters = filters()
                .nodeLabels(List.of("Nothing"))
                .edgeTypes(List.of())
                .createdAt(List.of(List.of(on(ComparisonOperator.IS_NULL))))
                .propertyFilters(List.of(property("missing", ComparisonOperator.EQUALS, "x")))
                .build();
        assertSameNodes(List.of(episode), search().episodeFulltextSearch("keyword", filters, List.of(group), LIMIT));
    }
}
