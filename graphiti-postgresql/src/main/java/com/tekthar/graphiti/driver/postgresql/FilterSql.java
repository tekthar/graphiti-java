// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_filters.py (Graphiti v0.31.2), by way of graphiti-net's
// src/GraphitiNet.PostgreSql/Internal/FilterSql.cs: the Cypher filter constructors become parameterised SQL over the
// driver's tables.

package com.tekthar.graphiti.driver.postgresql;

import com.tekthar.graphiti.driver.inprocess.JsonValues;
import com.tekthar.graphiti.search.ComparisonOperator;
import com.tekthar.graphiti.search.DateFilter;
import com.tekthar.graphiti.search.PropertyFilter;
import com.tekthar.graphiti.search.SearchFilters;
import com.tekthar.graphiti.utils.Validation;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Translates {@link SearchFilters} into SQL conditions.
 *
 * <p>As upstream, entity and community searches use only the node filters (labels, plus property filters on the
 * {@code attributes} column), and fact searches use all of them; date filters apply to facts only.
 *
 * <p>Differences from upstream's Cypher: each date filter gets its own parameter (upstream reuses one name per
 * position, so OR groups could overwrite each other's values); an empty list matches nothing instead of producing
 * invalid syntax; property filters are applied (upstream's Neo4j driver ignores them).
 */
final class FilterSql {
    private FilterSql() {
    }

    /** The conditions for an entity alias. */
    static List<String> nodeConditions(SqlBuilder b, SearchFilters filters, String n) {
        List<String> conditions = new ArrayList<>();
        if (filters.getNodeLabels() != null) {
            conditions.add(labelCondition(b, filters.getNodeLabels(), n));
        }
        addPropertyConditions(b, filters.getPropertyFilters(), n + ".attributes", conditions);
        return conditions;
    }

    /** Whether fact conditions need the source ({@code n}) and target ({@code m}) entities joined. */
    static boolean needsEndpoints(SearchFilters filters) {
        return filters.getNodeLabels() != null;
    }

    /**
     * The conditions for a fact alias; {@code n} and {@code m} are the joined source and target entities when
     * {@link #needsEndpoints} is true.
     */
    static List<String> edgeConditions(SqlBuilder b, SearchFilters filters, String e, String n, String m) {
        List<String> conditions = new ArrayList<>();
        if (filters.getEdgeTypes() != null) {
            conditions.add(e + ".name = ANY(" + b.textArray(filters.getEdgeTypes()) + ")");
        }
        if (filters.getEdgeUuids() != null) {
            conditions.add(e + ".uuid = ANY(" + b.textArray(filters.getEdgeUuids()) + ")");
        }
        if (filters.getEdgeSourceNodeUuids() != null) {
            conditions.add(e + ".source_node_uuid = ANY(" + b.textArray(filters.getEdgeSourceNodeUuids()) + ")");
        }
        if (filters.getEdgeTargetNodeUuids() != null) {
            conditions.add(e + ".target_node_uuid = ANY(" + b.textArray(filters.getEdgeTargetNodeUuids()) + ")");
        }
        if (filters.getNodeLabels() != null) {
            conditions.add(labelCondition(b, filters.getNodeLabels(), n));
            conditions.add(labelCondition(b, filters.getNodeLabels(), m));
        }

        addDateCondition(b, filters.getValidAt(), e + ".valid_at", conditions);
        addDateCondition(b, filters.getInvalidAt(), e + ".invalid_at", conditions);
        addDateCondition(b, filters.getCreatedAt(), e + ".created_at", conditions);
        addDateCondition(b, filters.getExpiredAt(), e + ".expired_at", conditions);
        addPropertyConditions(b, filters.getPropertyFilters(), e + ".attributes", conditions);
        return conditions;
    }

    /** Joins conditions with AND, prefixed with {@code prefix}, or empty. */
    static String where(Collection<String> conditions, String prefix) {
        return conditions.isEmpty() ? "" : prefix + String.join(" AND ", conditions);
    }

    private static String labelCondition(SqlBuilder b, List<String> labels, String alias) {
        // Defence in depth, as upstream: labels are validated again here.
        Validation.validateNodeLabels(labels);
        // Every upstream entity carries the Entity label, so filtering on it matches every entity.
        String p = b.textArray(labels);
        return "(" + alias + ".labels && " + p + " OR 'Entity' = ANY(" + p + "))";
    }

    private static void addDateCondition(SqlBuilder b, List<List<DateFilter>> orGroups, String column,
            List<String> conditions) {
        if (orGroups == null) {
            return;
        }
        // An empty list, at either level, matches nothing.
        List<String> ors = new ArrayList<>();
        for (List<DateFilter> andGroup : orGroups) {
            if (andGroup.isEmpty()) {
                ors.add("FALSE");
                continue;
            }
            List<String> ands = new ArrayList<>();
            for (DateFilter filter : andGroup) {
                ands.add(dateComparison(b, filter, column));
            }
            ors.add("(" + String.join(" AND ", ands) + ")");
        }
        if (ors.isEmpty()) {
            ors.add("FALSE");
        }
        conditions.add("(" + String.join(" OR ", ors) + ")");
    }

    private static String dateComparison(SqlBuilder b, DateFilter filter, String column) {
        if (filter.getComparisonOperator() == ComparisonOperator.IS_NULL) {
            return "(" + column + " IS NULL)";
        }
        if (filter.getComparisonOperator() == ComparisonOperator.IS_NOT_NULL) {
            return "(" + column + " IS NOT NULL)";
        }
        String value = b.time(filter.getDate());
        return "(" + column + " " + operator(filter.getComparisonOperator()) + " " + value + ")";
    }

    private static void addPropertyConditions(SqlBuilder b, List<PropertyFilter> filters, String column,
            List<String> conditions) {
        if (filters == null) {
            return;
        }
        if (filters.isEmpty()) {
            conditions.add("FALSE");
            return;
        }

        for (PropertyFilter filter : filters) {
            String name = b.text(filter.getPropertyName());
            String field = "(" + column + " -> " + name + ")";
            ComparisonOperator op = filter.getComparisonOperator();
            if (op == ComparisonOperator.IS_NULL) {
                conditions.add("(" + field + " IS NULL OR " + field + " = 'null'::jsonb)");
                continue;
            }
            if (op == ComparisonOperator.IS_NOT_NULL) {
                conditions.add("(" + field + " IS NOT NULL AND " + field + " <> 'null'::jsonb)");
                continue;
            }

            // A comparison with a missing value, or across types, is false. Numbers compare numerically, strings
            // ordinally (the "C" collation), anything else (booleans) by JSON equality.
            String text = "(" + field + " #>> '{}')";
            Object value = filter.getPropertyValue();
            if (value == null) {
                conditions.add("FALSE");
            } else if (value instanceof String || value instanceof Character) {
                conditions.add("(jsonb_typeof(" + field + ") = 'string' AND " + text + " COLLATE \"C\" "
                        + operator(op) + " " + b.text(value.toString()) + " COLLATE \"C\")");
            } else if (value instanceof Number) {
                conditions.add("(jsonb_typeof(" + field + ") = 'number' AND " + text + "::numeric " + operator(op)
                        + " CAST(" + b.text(numericText((Number) value)) + " AS numeric))");
            } else if (op == ComparisonOperator.EQUALS || op == ComparisonOperator.NOT_EQUALS) {
                String json = b.jsonb(JsonValues.toJson(JsonValues.normalizeValue(value)));
                conditions.add("(" + field + " IS NOT NULL AND jsonb_typeof(" + field + ") = jsonb_typeof(" + json
                        + ") AND " + field + " " + operator(op) + " " + json + ")");
            } else {
                conditions.add("FALSE");
            }
        }
    }

    /** A number as PostgreSQL's {@code numeric} reads it. */
    private static String numericText(Number value) {
        if (value instanceof BigDecimal) {
            return ((BigDecimal) value).toPlainString();
        }
        if (value instanceof BigInteger || value instanceof Long || value instanceof Integer
                || value instanceof Short || value instanceof Byte) {
            return value.toString();
        }
        double d = value.doubleValue();
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            // numeric reads NaN, Infinity and -Infinity (PostgreSQL 14 and later).
            return Double.toString(d);
        }
        // The float's or double's shortest decimal form, as .NET's Convert.ToDecimal.
        return new BigDecimal(value instanceof Float ? Float.toString(value.floatValue()) : Double.toString(d))
                .toPlainString();
    }

    private static String operator(ComparisonOperator op) {
        switch (op) {
            case EQUALS:
                return "=";
            case NOT_EQUALS:
                return "<>";
            case GREATER_THAN:
                return ">";
            case LESS_THAN:
                return "<";
            case GREATER_THAN_EQUAL:
                return ">=";
            case LESS_THAN_EQUAL:
                return "<=";
            default:
                throw new IllegalArgumentException("Comparison operator " + op);
        }
    }
}
