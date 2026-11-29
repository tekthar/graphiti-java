// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Acceptance.Tests/Harness.cs (no upstream counterpart). graphiti-java
// adds the Active Objects driver.

package com.tekthar.graphiti.acceptance;

import com.tekthar.graphiti.Graphiti;
import com.tekthar.graphiti.GroupLock;
import com.tekthar.graphiti.ModelCallGate;
import com.tekthar.graphiti.acceptance.Fakes.ScriptedLlm;
import com.tekthar.graphiti.acceptance.Fakes.WordHashEmbedder;
import com.tekthar.graphiti.acceptance.Fakes.WordOverlapCrossEncoder;
import com.tekthar.graphiti.driver.GraphDriver;
import com.tekthar.graphiti.driver.activeobjects.ActiveObjectsGraphDriver;
import com.tekthar.graphiti.driver.inmemory.InMemoryGraphDriver;
import com.tekthar.graphiti.driver.postgresql.PostgresDriver;
import com.tekthar.graphiti.driver.postgresql.PostgresGraphOptions;
import com.tekthar.graphiti.testsupport.AoDatabase;
import com.tekthar.graphiti.testsupport.TestPostgres;
import java.util.Map;
import java.util.UUID;

/**
 * One {@link Graphiti} over a fresh store, with the scripted model and embedder. On PostgreSQL each harness uses its
 * own schema, dropped on close; the test is skipped when the server cannot be reached. On Active Objects each harness
 * uses its own in-memory H2 database.
 */
final class Harness implements AutoCloseable {
    /** The storage backends every criterion runs against. */
    static final String IN_MEMORY = "in-memory";
    static final String POSTGRESQL = "postgresql";
    static final String ACTIVE_OBJECTS = "activeobjects";

    final Graphiti graphiti;
    final ScriptedLlm llm;
    final WordHashEmbedder embedder;

    /** The PostgreSQL schema, or {@code null}. */
    final String schema;

    private final AoDatabase aoDatabase;

    private Harness(Graphiti graphiti, ScriptedLlm llm, WordHashEmbedder embedder, String schema,
            AoDatabase aoDatabase) {
        this.graphiti = graphiti;
        this.llm = llm;
        this.embedder = embedder;
        this.schema = schema;
        this.aoDatabase = aoDatabase;
    }

    static Harness create(String driverKind, ScriptedLlm llm) {
        return create(driverKind, llm, null, null, null);
    }

    static Harness create(String driverKind, ScriptedLlm llm, GroupLock groupLock, ModelCallGate gate,
            Map<String, String> textSearchConfigs) {
        String schema = null;
        AoDatabase aoDatabase = null;
        GraphDriver driver;
        if (POSTGRESQL.equals(driverKind)) {
            TestPostgres.skipIfUnavailable();
            schema = TestPostgres.newSchema("acc_");
            driver = new PostgresDriver(TestPostgres.dataSource(), options(schema, textSearchConfigs, ""));
        } else if (ACTIVE_OBJECTS.equals(driverKind)) {
            aoDatabase = AoDatabase.create();
            driver = new ActiveObjectsGraphDriver(aoDatabase.activeObjects(), null);
        } else {
            driver = new InMemoryGraphDriver();
        }
        return create(driver, llm, groupLock, gate, schema, aoDatabase);
    }

    static Harness create(GraphDriver driver, ScriptedLlm llm, GroupLock groupLock, ModelCallGate gate,
            String schema, AoDatabase aoDatabase) {
        WordHashEmbedder embedder = new WordHashEmbedder();
        Graphiti.Builder builder = Graphiti.builder(driver).llmClient(llm).embedder(embedder)
                .crossEncoder(new WordOverlapCrossEncoder());
        if (groupLock != null) {
            builder.groupLock(groupLock);
        }
        if (gate != null) {
            builder.modelCallGate(gate);
        }
        Graphiti graphiti = builder.build();
        graphiti.buildIndicesAndConstraints().join();
        return new Harness(graphiti, llm, embedder, schema, aoDatabase);
    }

    static PostgresGraphOptions options(String schema, Map<String, String> textSearchConfigs, String tablePrefix) {
        PostgresGraphOptions.Builder builder = PostgresGraphOptions.builder().schema(schema).tablePrefix(tablePrefix)
                .embeddingDimension(WordHashEmbedder.DIMENSION);
        if (textSearchConfigs != null) {
            builder.textSearchConfigs(textSearchConfigs);
        }
        return builder.build();
    }

    static String newGroup() {
        return "g" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    @Override
    public void close() {
        try {
            graphiti.close();
        } finally {
            if (schema != null) {
                TestPostgres.dropSchema(schema);
            }
            if (aoDatabase != null) {
                aoDatabase.close();
            }
        }
    }
}
