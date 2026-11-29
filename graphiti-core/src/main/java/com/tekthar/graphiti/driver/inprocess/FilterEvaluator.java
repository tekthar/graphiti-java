// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/InMemory/FilterEvaluator.cs (no upstream counterpart).

package com.tekthar.graphiti.driver.inprocess;

import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.search.ComparisonOperator;
import com.tekthar.graphiti.search.DateFilter;
import com.tekthar.graphiti.search.PropertyFilter;
import com.tekthar.graphiti.search.SearchFilters;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Evaluates {@link SearchFilters} against records, with SQL/Cypher null semantics: a comparison with a missing value
 * is false; only {@link ComparisonOperator#IS_NULL} matches it.
 */
public final class FilterEvaluator {
    /** The label every entity carries implicitly, as upstream's {@code :Entity} label. */
    public static final String ENTITY_LABEL = "Entity";

    private FilterEvaluator() {
    }

    /** Whether a group passes the group id restriction ({@code null} means every group; empty means none). */
    public static boolean inGroups(Collection<String> groupIds, String groupId) {
        return groupIds == null || groupIds.contains(groupId);
    }

    /** Entity filters: node labels and property filters on attributes. */
    public static boolean matchesNode(SearchFilters filters, EntityNode node) {
        return hasLabel(filters.getNodeLabels(), node)
                && matchesProperties(filters.getPropertyFilters(), node.getAttributes());
    }

    /**
     * Fact filters: every field.
     *
     * @param source the source entity, or {@code null} if missing
     * @param target the target entity, or {@code null} if missing
     */
    public static boolean matchesEdge(SearchFilters filters, EntityEdge edge, EntityNode source, EntityNode target) {
        if (filters.getEdgeTypes() != null && !filters.getEdgeTypes().contains(edge.getName())) {
            return false;
        }
        if (filters.getEdgeUuids() != null && !filters.getEdgeUuids().contains(edge.getUuid())) {
            return false;
        }
        if (filters.getEdgeSourceNodeUuids() != null
                && !filters.getEdgeSourceNodeUuids().contains(edge.getSourceNodeUuid())) {
            return false;
        }
        if (filters.getEdgeTargetNodeUuids() != null
                && !filters.getEdgeTargetNodeUuids().contains(edge.getTargetNodeUuid())) {
            return false;
        }
        if (filters.getNodeLabels() != null
                && (source == null || target == null || !hasLabel(filters.getNodeLabels(), source)
                        || !hasLabel(filters.getNodeLabels(), target))) {
            return false;
        }

        return matchesDates(filters.getValidAt(), edge.getValidAt())
                && matchesDates(filters.getInvalidAt(), edge.getInvalidAt())
                && matchesDates(filters.getCreatedAt(), edge.getCreatedAt())
                && matchesDates(filters.getExpiredAt(), edge.getExpiredAt())
                && matchesProperties(filters.getPropertyFilters(), edge.getAttributes());
    }

    private static boolean hasLabel(List<String> labels, EntityNode node) {
        if (labels == null) {
            return true;
        }
        for (String label : labels) {
            if (ENTITY_LABEL.equals(label) || node.getLabels().contains(label)) {
                return true;
            }
        }
        return false;
    }

    /** OR over the groups, AND within each group. A {@code null} list does not restrict. */
    private static boolean matchesDates(List<List<DateFilter>> orGroups, OffsetDateTime value) {
        if (orGroups == null) {
            return true;
        }
        for (List<DateFilter> andGroup : orGroups) {
            boolean all = true;
            for (DateFilter filter : andGroup) {
                if (!matchesDate(filter, value)) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesDate(DateFilter filter, OffsetDateTime value) {
        switch (filter.getComparisonOperator()) {
            case IS_NULL:
                return value == null;
            case IS_NOT_NULL:
                return value != null;
            default:
                if (value == null || filter.getDate() == null) {
                    return false;
                }
                // Compare instants: offsets do not matter.
                return compare(filter.getComparisonOperator(),
                        value.toInstant().compareTo(filter.getDate().toInstant()));
        }
    }

    private static boolean matchesProperties(List<PropertyFilter> filters, Map<String, Object> attributes) {
        if (filters == null) {
            return true;
        }
        for (PropertyFilter filter : filters) {
            if (!matchesProperty(filter, attributes)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesProperty(PropertyFilter filter, Map<String, Object> attributes) {
        Object value = attributes == null ? null : attributes.get(filter.getPropertyName());
        switch (filter.getComparisonOperator()) {
            case IS_NULL:
                return value == null;
            case IS_NOT_NULL:
                return value != null;
            default:
                break;
        }

        Object expected = filter.getPropertyValue();
        if (value == null || expected == null) {
            return false;
        }

        Double number = JsonValues.asNumber(value);
        Double expectedNumber = JsonValues.asNumber(expected);
        if (number != null && expectedNumber != null) {
            double a = number;
            double b = expectedNumber;
            // As .NET's double.CompareTo: 0.0 equals -0.0, NaN sorts first and equals itself.
            int comparison = a < b ? -1 : a > b ? 1 : a == b ? 0 : Double.compare(a, b);
            return compare(filter.getComparisonOperator(), comparison);
        }
        if (value instanceof String && expected instanceof String) {
            return compare(filter.getComparisonOperator(), ((String) value).compareTo((String) expected));
        }
        if (value instanceof Boolean && expected instanceof Boolean) {
            return compare(filter.getComparisonOperator(), Boolean.compare((Boolean) value, (Boolean) expected));
        }

        // Different types never compare, as in Cypher.
        return false;
    }

    private static boolean compare(ComparisonOperator op, int comparison) {
        switch (op) {
            case EQUALS:
                return comparison == 0;
            case NOT_EQUALS:
                return comparison != 0;
            case GREATER_THAN:
                return comparison > 0;
            case LESS_THAN:
                return comparison < 0;
            case GREATER_THAN_EQUAL:
                return comparison >= 0;
            case LESS_THAN_EQUAL:
                return comparison <= 0;
            default:
                return false;
        }
    }
}
