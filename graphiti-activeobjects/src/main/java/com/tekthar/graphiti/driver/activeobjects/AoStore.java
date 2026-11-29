// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// graphiti-java addition: Active Objects storage (no upstream or graphiti-net counterpart).

package com.tekthar.graphiti.driver.activeobjects;

import com.atlassian.activeobjects.external.ActiveObjects;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import net.java.ao.Query;

/**
 * Portable queries over the graph tables. Every query is a simple {@code WHERE} on indexed columns (Active Objects
 * quotes the upper-case column names in it); ordering, exact string comparison and anything else a database might do
 * differently (collations, case-insensitive MySQL comparisons, Oracle's empty strings) happens in Java.
 *
 * <p>{@code IN} lists are split into chunks of {@link #CHUNK} values, within Oracle's 1000-item and SQL Server's
 * 2100-parameter limits.
 */
final class AoStore {
    /** The most values in one {@code IN} list. */
    static final int CHUNK = 500;

    final ActiveObjects ao;
    private final Runnable onWrite;

    AoStore(ActiveObjects ao, Runnable onWrite) {
        this.ao = Objects.requireNonNull(ao, "ao");
        this.onWrite = Objects.requireNonNull(onWrite, "onWrite");
    }

    /** Runs reads in one transaction. Do not nest: call it once per public driver call. */
    <T> T read(Supplier<T> work) {
        return ao.executeInTransaction(work::get);
    }

    /** Runs writes in one transaction, then tells the search cache that the graph changed. */
    <T> T write(Supplier<T> work) {
        try {
            return ao.executeInTransaction(work::get);
        } finally {
            onWrite.run();
        }
    }

    /** As {@link #write(Supplier)}, for work with no result. */
    void writeVoid(Runnable work) {
        write(() -> {
            work.run();
            return null;
        });
    }

    // ------------------------------------------------------------------------------------------------ queries

    /** Rows matching a where clause, or every row if {@code where} is {@code null}. */
    <E extends AoRecord> List<E> find(Class<E> type, String columns, String where, Object... params) {
        Query query = Query.select(columns);
        if (where != null) {
            query = query.where(where, params);
        }
        return Arrays.asList(ao.find(type, query));
    }

    /**
     * Rows whose {@code column} is one of {@code values} (compared exactly, in Java, through {@code getter}), with an
     * optional further condition ({@code andWhere}, with {@code andParams}).
     */
    <E extends AoRecord> List<E> findIn(Class<E> type, String columns, String column, Collection<String> values,
            Function<E, String> getter, String andWhere, Object... andParams) {
        Set<String> wanted = new LinkedHashSet<>();
        for (String v : values) {
            if (v != null) {
                wanted.add(v);
            }
        }
        List<E> result = new ArrayList<>();
        for (List<String> chunk : chunks(wanted)) {
            String where = column + " IN (" + placeholders(chunk.size()) + ")";
            List<Object> params = new ArrayList<>(chunk);
            if (andWhere != null) {
                where = where + " AND (" + andWhere + ")";
                params.addAll(Arrays.asList(andParams));
            }
            for (E row : find(type, columns, where, params.toArray())) {
                if (wanted.contains(getter.apply(row))) {
                    result.add(row);
                }
            }
        }
        return result;
    }

    /** Rows with these ids, one per id (the newest row if an id was stored twice). */
    <E extends AoRecord> List<E> findByUuids(Class<E> type, String columns, Collection<String> uuids) {
        return latest(findIn(type, columns, "UUID", uuids, AoRecord::getUuid, null));
    }

    /**
     * Rows in these groups, one per id. {@code ""} also matches {@code NULL}, as Oracle stores an empty group id.
     */
    <E extends AoRecord> List<E> findByGroups(Class<E> type, String columns, Collection<String> groupIds) {
        Set<String> groups = new LinkedHashSet<>(groupIds);
        List<E> rows = new ArrayList<>();
        for (List<String> chunk : chunks(groups)) {
            String where = "GROUP_ID IN (" + placeholders(chunk.size()) + ")";
            if (chunk.contains("")) {
                where = "(" + where + " OR GROUP_ID IS NULL)";
            }
            for (E row : find(type, columns, where, chunk.toArray())) {
                if (groups.contains(Columns.text(row.getGroupId()))) {
                    rows.add(row);
                }
            }
        }
        return latest(rows);
    }

    /** Every row, one per id. */
    <E extends AoRecord> List<E> findAll(Class<E> type, String columns) {
        return latest(find(type, columns, null));
    }

    /** Edges whose source or target is one of {@code nodeUuids}. */
    <E extends AoEdge> List<E> findTouching(Class<E> type, String columns, Collection<String> nodeUuids) {
        Map<String, E> rows = new LinkedHashMap<>();
        for (E row : findIn(type, columns, "SOURCE_UUID", nodeUuids, AoEdge::getSourceUuid, null)) {
            rows.put(row.getUuid() + "\u0000" + row.getID(), row);
        }
        for (E row : findIn(type, columns, "TARGET_UUID", nodeUuids, AoEdge::getTargetUuid, null)) {
            rows.put(row.getUuid() + "\u0000" + row.getID(), row);
        }
        return latest(new ArrayList<>(rows.values()));
    }

    // ------------------------------------------------------------------------------------------------ writes

    /** Inserts rows (each map holds every column), in chunks. */
    <E extends AoRecord> void insert(Class<E> type, List<Map<String, Object>> rows) {
        for (int i = 0; i < rows.size(); i += CHUNK) {
            ao.create(type, new ArrayList<>(rows.subList(i, Math.min(rows.size(), i + CHUNK))));
        }
    }

    /** Deletes the rows whose {@code column} is one of {@code values}. */
    void deleteIn(Class<? extends AoRecord> type, String column, Collection<String> values) {
        for (List<String> chunk : chunks(new LinkedHashSet<>(values))) {
            ao.deleteWithSQL(type, column + " IN (" + placeholders(chunk.size()) + ")", chunk.toArray());
        }
    }

    /** Deletes every row of a table. */
    void deleteAll(Class<? extends AoRecord> type) {
        ao.deleteWithSQL(type, "ID IS NOT NULL");
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /**
     * One row per id: the one with the highest {@code ID}. Upserts delete and insert in one transaction, so an id is
     * stored twice only if two transactions inserted it at once; the later insert wins, as the later save would.
     */
    static <E extends AoRecord> List<E> latest(List<E> rows) {
        Map<String, E> byUuid = new LinkedHashMap<>();
        for (E row : rows) {
            E seen = byUuid.get(row.getUuid());
            if (seen == null || seen.getID() < row.getID()) {
                byUuid.put(row.getUuid(), row);
            }
        }
        return new ArrayList<>(byUuid.values());
    }

    /** The ids of the rows. */
    static <E extends AoRecord> Set<String> uuids(Collection<E> rows) {
        Set<String> result = new LinkedHashSet<>();
        for (E row : rows) {
            result.add(row.getUuid());
        }
        return result;
    }

    /** The distinct non-null values, as a set. */
    static Set<String> distinct(Collection<String> values) {
        Set<String> result = new HashSet<>();
        for (String v : values) {
            if (v != null) {
                result.add(v);
            }
        }
        return result;
    }

    static List<List<String>> chunks(Collection<String> values) {
        if (values.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> all = new ArrayList<>(values);
        List<List<String>> result = new ArrayList<>();
        for (int i = 0; i < all.size(); i += CHUNK) {
            result.add(all.subList(i, Math.min(all.size(), i + CHUNK)));
        }
        return result;
    }

    static String placeholders(int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            sb.append(i == 0 ? "?" : ", ?");
        }
        return sb.toString();
    }
}
