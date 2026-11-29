// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Acceptance.Tests/Issue2Tests.cs (no upstream counterpart).

package com.tekthar.graphiti.acceptance;

import static com.tekthar.graphiti.acceptance.Fakes.list;
import static com.tekthar.graphiti.acceptance.Support.JAN;
import static com.tekthar.graphiti.acceptance.Support.JUN;
import static com.tekthar.graphiti.acceptance.Support.MAR;
import static com.tekthar.graphiti.acceptance.Support.add;
import static com.tekthar.graphiti.acceptance.Support.any;
import static com.tekthar.graphiti.acceptance.Support.entities;
import static com.tekthar.graphiti.acceptance.Support.sameInstant;
import static com.tekthar.graphiti.acceptance.Support.single;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.AddEpisodeResults;
import com.tekthar.graphiti.SearchOptions;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedEpisode;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedFact;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedLlm;
import com.tekthar.graphiti.models.EntityEdge;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * AbpAgent's suggested order of work, tekthar/graphiti-net#2. The parity criteria (customer-support and Arabic
 * datasets on recorded answers) are covered by {@code com.tekthar.graphiti.parity.ParityRunTest}; see
 * docs/acceptance.md.
 */
class Issue2Test {
    private static final ScriptedEpisode PARIS = new ScriptedEpisode("Alice lives in Paris.", list("Alice", "Paris"),
            new ScriptedFact("Alice", "LIVES_IN", "Paris", "Alice lives in Paris.", "2026-01-10T09:00:00Z", null,
                    null));

    private static final ScriptedEpisode ACME = new ScriptedEpisode("Bob works at Acme.", list("Bob", "Acme"),
            new ScriptedFact("Bob", "WORKS_AT", "Acme", "Bob works at Acme.", "2026-03-01T09:00:00Z", null, null));

    private static final ScriptedEpisode LONDON = new ScriptedEpisode("Alice moved to London.",
            list("Alice", "London"), new ScriptedFact("Alice", "LIVES_IN", "London", "Alice lives in London.",
                    "2026-06-01T09:00:00Z", list("Alice lives in Paris."), null));

    @ParameterizedTest
    @ValueSource(strings = {Harness.IN_MEMORY, Harness.POSTGRESQL, Harness.ACTIVE_OBJECTS})
    void episodeTextToSearchResultFindsTheCurrentFactAndTheClosedFact(String driver) {
        try (Harness h = Harness.create(driver, new ScriptedLlm(PARIS, ACME, LONDON))) {
            String group = Harness.newGroup();

            AddEpisodeResults first = add(h, group, PARIS.body, JAN);
            add(h, group, ACME.body, MAR);
            AddEpisodeResults third = add(h, group, LONDON.body, JUN);

            // The third episode closed the first one's fact.
            assertTrue(any(third.getEdges(),
                    e -> e.getFact().equals("Alice lives in Paris.") && sameInstant(e.getInvalidAt(), JUN)));

            List<EntityEdge> facts = h.graphiti.search("Where does Alice live? Alice lives in",
                    SearchOptions.builder().groupIds(list(group)).build()).join();

            EntityEdge current = single(facts, e -> e.getFact().equals("Alice lives in London."));
            assertTrue(sameInstant(JUN, current.getValidAt()), String.valueOf(current.getValidAt()));
            assertNull(current.getInvalidAt());
            assertNull(current.getExpiredAt());
            assertEquals(list(third.getEpisode().getUuid()), current.getEpisodes());

            EntityEdge closed = single(facts, e -> e.getFact().equals("Alice lives in Paris."));
            assertTrue(sameInstant(JAN, closed.getValidAt()), String.valueOf(closed.getValidAt()));
            assertTrue(sameInstant(JUN, closed.getInvalidAt()), String.valueOf(closed.getInvalidAt()));
            assertNotNull(closed.getExpiredAt());
            assertEquals(list(first.getEpisode().getUuid()), closed.getEpisodes());

            // Both facts hang off the one Alice.
            assertEquals(current.getSourceNodeUuid(), closed.getSourceNodeUuid());
            single(entities(h, group), n -> n.getName().equals("Alice"));
        }
    }
}
