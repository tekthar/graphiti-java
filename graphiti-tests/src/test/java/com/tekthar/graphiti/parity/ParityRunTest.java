// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Parity.Tests/ParityRunTests.cs (no upstream counterpart). graphiti-java
// replays on Active Objects as well; graphiti-net's SQL Server runs have no Java counterpart.

package com.tekthar.graphiti.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.activeobjects.ActiveObjectsGraphDriver;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.driver.postgresql.PostgresDriver;
import com.tekthar.graphiti.driver.postgresql.PostgresGraphOptions;
import com.tekthar.graphiti.testsupport.AoDatabase;
import com.tekthar.graphiti.testsupport.TestPostgres;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Runs each parity dataset through the whole graphiti-java pipeline on upstream's recorded model answers and
 * embeddings, and compares the graph with upstream's: every prompt must be one upstream sent (word for word, up to
 * the order of an indexed candidate list), every embedded text one upstream embedded, the entity names the same, and
 * every upstream fact (endpoints, name, text, valid and invalid dates, expiry) present. Summaries and search results
 * are compared and reported, as graphiti-net does, but not asserted.
 */
class ParityRunTest {
    @ParameterizedTest
    @ValueSource(strings = {"customer-support", "arabic"})
    void ingestionMatchesUpstreamOnRecordedAnswers(String dataset) {
        run(dataset, new InMemoryGraphDriver(), false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"customer-support"})
    void bulkIngestionMatchesUpstreamOnRecordedAnswers(String dataset) {
        run(dataset, new InMemoryGraphDriver(), true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"customer-support", "arabic"})
    void ingestionOnPostgresqlMatchesUpstreamOnRecordedAnswers(String dataset) {
        runOnPostgres(dataset, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"customer-support"})
    void bulkIngestionOnPostgresqlMatchesUpstreamOnRecordedAnswers(String dataset) {
        runOnPostgres(dataset, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {"customer-support", "arabic"})
    void ingestionOnActiveObjectsMatchesUpstreamOnRecordedAnswers(String dataset) {
        runOnActiveObjects(dataset, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"customer-support"})
    void bulkIngestionOnActiveObjectsMatchesUpstreamOnRecordedAnswers(String dataset) {
        runOnActiveObjects(dataset, true);
    }

    private static void runOnPostgres(String dataset, boolean bulk) {
        TestPostgres.skipIfUnavailable();
        String schema = TestPostgres.newSchema("parity_");
        try {
            PostgresDriver driver = new PostgresDriver(TestPostgres.dataSource(), PostgresGraphOptions.builder()
                    .schema(schema).embeddingDimension(Recording.load(bulk ? ParityRun.bulkRecording(dataset)
                            : dataset).embeddingDim()).build());
            driver.graphOps().buildIndicesAndConstraints(true);
            run(dataset, driver, bulk);
        } finally {
            TestPostgres.dropSchema(schema);
        }
    }

    private static void runOnActiveObjects(String dataset, boolean bulk) {
        try (AoDatabase database = AoDatabase.create()) {
            run(dataset, new ActiveObjectsGraphDriver(database.activeObjects(), null), bulk);
        }
    }

    private static void run(String dataset, GraphDriver driver, boolean bulk) {
        AtomicReference<Replay.ReplayLLMClient> llm0 = new AtomicReference<>();
        ParityRun.Outcome outcome;
        try {
            outcome = ParityRun.run(dataset, driver, llm0::set, bulk);
        } catch (Replay.UnrecordedCallException | CompletionException e) {
            if (llm0.get() != null) {
                System.out.println(String.join("\n", llm0.get().log));
            }
            Replay.ReplayEmbedder embedder = ParityRun.lastEmbedder;
            System.out.println("embedding misses: "
                    + (embedder == null ? "" : String.join(" | ", embedder.misses)));
            throw e;
        }

        ParityRun.ParityResult upstream = ParityRun.ParityResult.loadUpstream(
                bulk ? ParityRun.bulkRecording(dataset) : dataset);
        ParityComparison report = ParityComparison.compare(upstream, outcome.result);
        System.out.println("parity " + dataset + (bulk ? " (bulk)" : "") + " on " + driver.getProvider() + ": "
                + outcome.llm.hits.size() + " prompts replayed, " + outcome.llm.reordered.size()
                + " through a reordered candidate list\n" + report);

        assertTrue(outcome.llm.misses.isEmpty(), () -> String.join("\n\n", outcome.llm.misses));
        assertTrue(outcome.embedder.misses.isEmpty(), () -> String.join("\n", outcome.embedder.misses));
        assertEquals(names(upstream), names(outcome.result), report::toString);
        assertEquals(report.upstreamFacts, report.matchedFacts, report::toString);
    }

    private static List<String> names(ParityRun.ParityResult result) {
        List<String> names = new ArrayList<>();
        for (ParityRun.ParityEntity e : result.entities) {
            names.add(e.name);
        }
        return names;
    }
}
