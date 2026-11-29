// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects schema tests (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.java.ao.RawEntity;
import net.java.ao.atlassian.AtlassianFieldNameConverter;
import net.java.ao.atlassian.AtlassianIndexNameConverter;
import net.java.ao.atlassian.AtlassianSequenceNameConverter;
import net.java.ao.atlassian.AtlassianTableNameConverter;
import net.java.ao.atlassian.AtlassianTriggerNameConverter;
import net.java.ao.schema.Indexed;
import org.junit.jupiter.api.Test;

/**
 * The tables and columns stay within what Active Objects allows on every database it supports: names of at most 30
 * characters once prefixed (Oracle's identifier limit, which the Atlassian name converters enforce), no reserved
 * words, unlimited text where values can exceed 255 characters, and an index on every column the driver queries by.
 */
class ActiveObjectsSchemaTest {
    /** The providers whose reserved words Active Objects knows. */
    private static final List<String> PROVIDERS = Arrays.asList("H2DatabaseProvider", "HSQLDatabaseProvider",
            "MySQLDatabaseProvider", "OracleDatabaseProvider", "PostgreSQLDatabaseProvider",
            "SQLServerDatabaseProvider", "NuoDBDatabaseProvider", "DerbyDatabaseProvider");

    /** Columns that are queried with {@code WHERE}: they must be indexed, and short (not unlimited) text. */
    private static final Set<String> NODE_INDEXED = new HashSet<>(Arrays.asList("UUID", "GROUP_ID"));
    private static final Set<String> EDGE_INDEXED =
            new HashSet<>(Arrays.asList("UUID", "GROUP_ID", "SOURCE_UUID", "TARGET_UUID"));

    private static final Map<Class<?>, String> TABLES = new LinkedHashMap<>();

    static {
        TABLES.put(AoEpisode.class, "GR_EPISODE");
        TABLES.put(AoEntity.class, "GR_ENTITY");
        TABLES.put(AoFact.class, "GR_FACT");
        TABLES.put(AoMention.class, "GR_MENTION");
        TABLES.put(AoCommunity.class, "GR_COMMUNITY");
        TABLES.put(AoMember.class, "GR_MEMBER");
        TABLES.put(AoSaga.class, "GR_SAGA");
        TABLES.put(AoSagaEpisode.class, "GR_SAGA_EP");
        TABLES.put(AoNextEpisode.class, "GR_NEXT_EP");
    }

    private static Set<String> columns(Class<?> type) {
        AtlassianFieldNameConverter converter = new AtlassianFieldNameConverter();
        Set<String> result = new TreeSet<>();
        for (Method m : type.getMethods()) {
            if (m.getName().startsWith("get") && m.getDeclaringClass().getPackageName()
                    .equals(ActiveObjectsGraphDriver.class.getPackageName())) {
                result.add(converter.getName(m));
            }
        }
        result.add("ID");
        return result;
    }

    private static Set<String> reservedWords() throws Exception {
        Set<String> words = new HashSet<>();
        for (String provider : PROVIDERS) {
            Class<?> type = Class.forName("net.java.ao.db." + provider);
            for (Field f : type.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && Set.class.isAssignableFrom(f.getType())
                        && f.getName().contains("RESERVED")) {
                    f.setAccessible(true);
                    for (Object w : (Set<?>) f.get(null)) {
                        words.add(w.toString().toUpperCase(Locale.ROOT));
                    }
                }
            }
        }
        return words;
    }

    @Test
    void entityTypesAreTheNineTables() {
        assertEquals(new ArrayList<>(TABLES.keySet()), new ArrayList<Object>(ActiveObjectsGraphDriver.ENTITY_TYPES));
        assertEquals(9, ActiveObjectsGraphDriver.entityTypes().length);
    }

    @Test
    @SuppressWarnings("unchecked")
    void namesFitTheAtlassianLimitsAndAvoidReservedWords() throws Exception {
        Set<String> reserved = reservedWords();
        assertTrue(reserved.size() > 100, "reserved words found: " + reserved.size());
        AtlassianTableNameConverter tables = new AtlassianTableNameConverter(AoTestDatabase.PREFIX);
        AtlassianSequenceNameConverter sequences = new AtlassianSequenceNameConverter();
        AtlassianTriggerNameConverter triggers = new AtlassianTriggerNameConverter();
        AtlassianIndexNameConverter indexes = new AtlassianIndexNameConverter();
        AtlassianFieldNameConverter fields = new AtlassianFieldNameConverter();

        for (Map.Entry<Class<?>, String> entry : TABLES.entrySet()) {
            Class<? extends RawEntity<?>> type = (Class<? extends RawEntity<?>>) entry.getKey();
            String table = tables.getName(type);
            assertEquals(AoTestDatabase.TABLE_PREFIX + "_" + entry.getValue(), table);
            assertTrue(table.length() <= 30, table);
            assertFalse(reserved.contains(entry.getValue()), entry.getValue());
            assertTrue(sequences.getName(table, "ID").length() <= 30, sequences.getName(table, "ID"));
            assertTrue(triggers.autoIncrementName(table, "ID").length() <= 30, triggers.autoIncrementName(table, "ID"));

            for (String column : columns(type)) {
                assertTrue(column.length() <= 30, column);
                assertEquals(column.toUpperCase(Locale.ROOT), column);
                // ID is Active Objects' own primary key, which it always quotes.
                assertTrue("ID".equals(column) || !reserved.contains(column), table + "." + column + " is reserved");
                assertFalse(column.equals("NAME") || column.equals("SOURCE"), column);
                assertTrue(indexes.getName(table, column).length() <= 30, indexes.getName(table, column));
            }

            Set<String> indexed = new TreeSet<>();
            for (Method m : type.getMethods()) {
                if (m.isAnnotationPresent(Indexed.class)) {
                    assertEquals(type, m.getDeclaringClass(), "an index must be declared on the table's interface");
                    indexed.add(fields.getName(m));
                }
            }
            assertEquals(new TreeSet<>(AoEdge.class.isAssignableFrom(type) ? EDGE_INDEXED : NODE_INDEXED), indexed);
        }
    }

    @Test
    void theMigratedSchemaHasPrefixedTablesIndexesAndUnlimitedText() throws Exception {
        try (AoTestDatabase database = AoTestDatabase.create(); Connection c = database.connection()) {
            DatabaseMetaData meta = c.getMetaData();
            for (Map.Entry<Class<?>, String> entry : TABLES.entrySet()) {
                String table = AoTestDatabase.TABLE_PREFIX + "_" + entry.getValue();
                Map<String, String> columnTypes = new LinkedHashMap<>();
                Map<String, Integer> columnSizes = new LinkedHashMap<>();
                try (ResultSet rs = meta.getColumns(null, "PUBLIC", table, null)) {
                    while (rs.next()) {
                        columnTypes.put(rs.getString("COLUMN_NAME"), rs.getString("TYPE_NAME"));
                        columnSizes.put(rs.getString("COLUMN_NAME"), rs.getInt("COLUMN_SIZE"));
                    }
                }
                assertEquals(columns(entry.getKey()), new TreeSet<>(columnTypes.keySet()), table);

                Set<String> indexedColumns = new LinkedHashSet<>();
                try (ResultSet rs = meta.getIndexInfo(null, "PUBLIC", table, false, false)) {
                    while (rs.next()) {
                        indexedColumns.add(rs.getString("COLUMN_NAME"));
                    }
                }
                Set<String> wanted = AoEdge.class.isAssignableFrom(entry.getKey()) ? EDGE_INDEXED : NODE_INDEXED;
                assertTrue(indexedColumns.containsAll(wanted), table + " indexes " + indexedColumns);

                for (Map.Entry<String, String> column : columnTypes.entrySet()) {
                    String name = column.getKey();
                    String type = column.getValue();
                    if (wanted.contains(name)) {
                        assertEquals("CHARACTER VARYING", type, table + "." + name);
                        assertEquals(255, columnSizes.get(name), table + "." + name);
                    } else if (Arrays.asList("NODE_NAME", "LABELS", "SUMMARY", "ATTRS", "EMBEDDING", "CONTENT",
                            "SOURCE_DESCRIPTION", "ENTITY_EDGES", "METADATA", "FACT_NAME", "FACT", "EPISODES").contains(name)) {
                        assertEquals("CHARACTER LARGE OBJECT", type, table + "." + name);
                    }
                }
            }
        }
    }
}
