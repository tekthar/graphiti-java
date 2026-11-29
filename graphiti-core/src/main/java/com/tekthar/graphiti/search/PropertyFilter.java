// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_filters.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import java.util.Objects;

/** Compares a custom attribute with a value. Immutable. */
public final class PropertyFilter {
    private final String propertyName;
    private final Object propertyValue;
    private final ComparisonOperator comparisonOperator;

    public PropertyFilter(String propertyName, Object propertyValue, ComparisonOperator comparisonOperator) {
        this.propertyName = Objects.requireNonNull(propertyName, "propertyName");
        this.propertyValue = propertyValue;
        this.comparisonOperator = Objects.requireNonNull(comparisonOperator, "comparisonOperator");
    }

    /** The attribute name. */
    public String getPropertyName() {
        return propertyName;
    }

    /** The value: a string, a number, a boolean, or {@code null}. */
    public Object getPropertyValue() {
        return propertyValue;
    }

    /** The comparison. */
    public ComparisonOperator getComparisonOperator() {
        return comparisonOperator;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof PropertyFilter)) {
            return false;
        }
        PropertyFilter other = (PropertyFilter) o;
        return propertyName.equals(other.propertyName) && Objects.equals(propertyValue, other.propertyValue)
                && comparisonOperator == other.comparisonOperator;
    }

    @Override
    public int hashCode() {
        return Objects.hash(propertyName, propertyValue, comparisonOperator);
    }

    @Override
    public String toString() {
        return "PropertyFilter{propertyName=" + propertyName + ", propertyValue=" + propertyValue
                + ", comparisonOperator=" + comparisonOperator + "}";
    }
}
