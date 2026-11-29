// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects test support (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.activeobjects.test.TestActiveObjects;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import net.java.ao.EntityManager;
import net.java.ao.atlassian.AtlassianFieldNameConverter;
import net.java.ao.atlassian.AtlassianIndexNameConverter;
import net.java.ao.atlassian.AtlassianSequenceNameConverter;
import net.java.ao.atlassian.AtlassianTableNameConverter;
import net.java.ao.atlassian.AtlassianTriggerNameConverter;
import net.java.ao.atlassian.AtlassianUniqueNameConverter;
import net.java.ao.atlassian.TablePrefix;
import net.java.ao.builder.EntityManagerBuilder;

/**
 * A real Active Objects {@link EntityManager} with the name converters the Atlassian Active Objects plugin uses
 * ({@code AO_<hash>_} table prefix, upper-case names, the 30-character limit enforced), wrapped in the Active Objects
 * test library's {@link TestActiveObjects}. The schema is created with
 * {@code migrate(ActiveObjectsGraphDriver.entityTypes())}, as the host does for a plugin's {@code <ao>} module.
 *
 * <p>{@link #create()} uses a new in-memory H2 database. {@link #createPostgres(String, String, String)} uses a new
 * schema in an existing PostgreSQL database (dropped on close), for the optional PostgreSQL run.
 */
final class AoTestDatabase implements AutoCloseable {
    /** A table prefix like the host's: {@code AO_} and six hex digits of the plugin key's hash. */
    static final String TABLE_PREFIX = "AO_0A1B2C";

    static final TablePrefix PREFIX = name -> TABLE_PREFIX + "_" + name;

    private final String url;
    private final String user;
    private final String password;
    private final String schema;
    private final boolean dropSchemaOnClose;
    private final EntityManager entityManager;
    private final TestActiveObjects activeObjects;

    private AoTestDatabase(String url, String user, String password, String schema, boolean dropSchemaOnClose)
            throws SQLException {
        this.url = url;
        this.user = user;
        this.password = password;
        this.schema = schema;
        this.dropSchemaOnClose = dropSchemaOnClose;
        this.entityManager = EntityManagerBuilder.url(url).username(user).password(password).schema(schema).auto()
                .tableNameConverter(new AtlassianTableNameConverter(PREFIX))
                .fieldNameConverter(new AtlassianFieldNameConverter())
                .sequenceNameConverter(new AtlassianSequenceNameConverter())
                .triggerNameConverter(new AtlassianTriggerNameConverter())
                .indexNameConverter(new AtlassianIndexNameConverter())
                .uniqueNameConverter(new AtlassianUniqueNameConverter())
                .build();
        this.entityManager.migrate(ActiveObjectsGraphDriver.entityTypes());
        this.activeObjects = new TestActiveObjects(entityManager);
    }

    /** A new, empty in-memory H2 database with the graph tables. */
    static AoTestDatabase create() {
        try {
            return new AoTestDatabase("jdbc:h2:mem:graphiti-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "",
                    "PUBLIC", false);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A new, empty schema in a PostgreSQL database, with the graph tables. */
    static AoTestDatabase createPostgres(String url, String user, String password) {
        String schema = "ao_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        try (Connection c = DriverManager.getConnection(url, user, password); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA " + schema);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        try {
            return new AoTestDatabase(url, user, password, schema, true);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    ActiveObjects activeObjects() {
        return activeObjects;
    }

    EntityManager entityManager() {
        return entityManager;
    }

    String schema() {
        return schema;
    }

    /** A plain JDBC connection to the database, for checking the schema. */
    Connection connection() throws SQLException {
        return DriverManager.getConnection(url, user, password);
    }

    @Override
    public void close() {
        entityManager.getProvider().dispose();
        try (Connection c = connection(); Statement s = c.createStatement()) {
            s.execute(dropSchemaOnClose ? "DROP SCHEMA " + schema + " CASCADE" : "SHUTDOWN");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
