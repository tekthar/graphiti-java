// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects test support, as graphiti-activeobjects' AoTestDatabase (no upstream or
// graphiti-net counterpart).

package com.tekthar.graphiti.testsupport;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.activeobjects.test.TestActiveObjects;
import com.tekthar.graphiti.driver.activeobjects.ActiveObjectsGraphDriver;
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
 * A real Active Objects {@link EntityManager} on a new in-memory H2 database, with the name converters the Atlassian
 * Active Objects plugin uses ({@code AO_<hash>_} table prefix, upper-case names), wrapped in the Active Objects test
 * library's {@link TestActiveObjects}. The schema is created with {@code migrate(ActiveObjectsGraphDriver.entityTypes())},
 * as the host does for a plugin's {@code <ao>} module.
 */
public final class AoDatabase implements AutoCloseable {
    private static final String TABLE_PREFIX = "AO_0A1B2C";

    private final String url;
    private final EntityManager entityManager;
    private final TestActiveObjects activeObjects;

    private AoDatabase(String url) throws SQLException {
        this.url = url;
        TablePrefix prefix = name -> TABLE_PREFIX + "_" + name;
        this.entityManager = EntityManagerBuilder.url(url).username("sa").password("").schema("PUBLIC").auto()
                .tableNameConverter(new AtlassianTableNameConverter(prefix))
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
    public static AoDatabase create() {
        try {
            return new AoDatabase("jdbc:h2:mem:graphiti-tests-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public ActiveObjects activeObjects() {
        return activeObjects;
    }

    @Override
    public void close() {
        entityManager.getProvider().dispose();
        try (Connection c = DriverManager.getConnection(url, "sa", ""); Statement s = c.createStatement()) {
            s.execute("SHUTDOWN");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
