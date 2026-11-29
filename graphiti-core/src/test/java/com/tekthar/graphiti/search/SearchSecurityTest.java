// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/search/test_search_security.py (Graphiti v0.31.2), by way of graphiti-net. The query-builder
// tests (Neo4j, FalkorDB) belong to the drivers and are not ported here.

package com.tekthar.graphiti.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.GroupIdValidationException;
import com.tekthar.graphiti.NodeLabelValidationException;
import com.tekthar.graphiti.search.SearchFakes.FakeEmbedder;
import java.util.Collections;
import org.junit.jupiter.api.Test;

class SearchSecurityTest {
    @Test
    void searchFiltersRejectUnsafeNodeLabels() {
        NodeLabelValidationException ex = assertThrows(NodeLabelValidationException.class,
                () -> SearchFilters.builder()
                        .nodeLabels(Collections.singletonList("Entity`) WITH n MATCH (x) DETACH DELETE x //"))
                        .build());
        assertTrue(ex.getMessage().startsWith("node_labels must start with a letter or underscore"));
    }

    @Test
    void sharedSearchRejectsInvalidGroupIds() {
        FakeGraphDriver driver = new FakeGraphDriver();

        GroupIdValidationException ex = assertThrows(GroupIdValidationException.class,
                () -> SearchEngine.search(driver, new FakeEmbedder(1f), null, "test",
                        Collections.singletonList("bad\"group"), SearchConfig.builder().build(), SearchFilters.NONE));

        assertTrue(ex.getMessage().contains("must contain only alphanumeric"));
        assertTrue(driver.search.calls().isEmpty());
    }

    @Test
    void groupIdsAreValidatedEvenForABlankQuery() {
        assertThrows(GroupIdValidationException.class,
                () -> SearchEngine.search(new FakeGraphDriver(), new FakeEmbedder(1f), null, "   ",
                        Collections.singletonList("bad group"), SearchConfigRecipes.COMBINED_HYBRID_SEARCH_RRF,
                        SearchFilters.NONE));
    }

    @Test
    void overlongFulltextQueriesAreNotSentToTheDriver() {
        FakeGraphDriver driver = new FakeGraphDriver();
        String query = String.join(" ", Collections.nCopies(SearchUtils.MAX_QUERY_LENGTH, "word"));

        SearchResults results = SearchEngine.search(driver, new FakeEmbedder(1f), null, query, null,
                SearchConfigRecipes.COMBINED_HYBRID_SEARCH_RRF, SearchFilters.NONE);

        assertTrue(results.getEdges().isEmpty());
        assertEquals(0, driver.search.callCount("edgeFulltextSearch"));
        assertEquals(0, driver.search.callCount("nodeFulltextSearch"));
        assertEquals(0, driver.search.callCount("episodeFulltextSearch"));
        assertEquals(0, driver.search.callCount("communityFulltextSearch"));
        assertEquals(1, driver.search.callCount("edgeSimilaritySearch"));
    }
}
