// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.PostgreSql/SqlNames.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.postgresql;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Table names and schema-qualified identifiers for SQL. */
final class SqlNames {
    static final String EPISODES = "episodes";
    static final String ENTITIES = "entities";
    static final String COMMUNITIES = "communities";
    static final String SAGAS = "sagas";
    static final String EPISODIC_EDGES = "episodic_edges";
    static final String ENTITY_EDGES = "entity_edges";
    static final String COMMUNITY_EDGES = "community_edges";
    static final String HAS_EPISODE_EDGES = "has_episode_edges";
    static final String NEXT_EPISODE_EDGES = "next_episode_edges";

    /** The edge tables. */
    static final List<String> EDGE_TABLES = Collections.unmodifiableList(Arrays.asList(
            EPISODIC_EDGES, ENTITY_EDGES, COMMUNITY_EDGES, HAS_EPISODE_EDGES, NEXT_EPISODE_EDGES));

    /** The node tables. */
    static final List<String> NODE_TABLES = Collections.unmodifiableList(Arrays.asList(
            EPISODES, ENTITIES, COMMUNITIES, SAGAS));

    /** Every table, edges first, so dropping in this order is safe. */
    static final List<String> ALL_TABLES = Collections.unmodifiableList(Arrays.asList(
            EPISODIC_EDGES, ENTITY_EDGES, COMMUNITY_EDGES, HAS_EPISODE_EDGES, NEXT_EPISODE_EDGES,
            EPISODES, ENTITIES, COMMUNITIES, SAGAS));

    private final String schema;
    private final String quotedSchema;
    private final String prefix;

    SqlNames(PostgresGraphOptions options) {
        // The schema and prefix were validated as plain identifiers, so quoting them is safe.
        this.schema = options.getSchema();
        this.quotedSchema = quote(options.getSchema());
        this.prefix = options.getTablePrefix();
    }

    String schema() {
        return schema;
    }

    String quotedSchema() {
        return quotedSchema;
    }

    /** The table name prefix. */
    String prefix() {
        return prefix;
    }

    /** The table's name in the database (with the prefix). */
    String name(String table) {
        return prefix + table;
    }

    /** The schema-qualified, quoted table name (with the prefix). */
    String table(String table) {
        return quotedSchema + "." + quote(prefix + table);
    }

    static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
