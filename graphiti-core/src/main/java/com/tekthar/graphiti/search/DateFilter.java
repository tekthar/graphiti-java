// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_filters.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import java.time.OffsetDateTime;
import java.util.Objects;

/** Compares a date field with a value. Immutable. */
public final class DateFilter {
    private final OffsetDateTime date;
    private final ComparisonOperator comparisonOperator;

    public DateFilter(OffsetDateTime date, ComparisonOperator comparisonOperator) {
        this.date = date;
        this.comparisonOperator = Objects.requireNonNull(comparisonOperator, "comparisonOperator");
    }

    /** The value to compare with. Not used by {@code IS_NULL} and {@code IS_NOT_NULL}. */
    public OffsetDateTime getDate() {
        return date;
    }

    /** The comparison. */
    public ComparisonOperator getComparisonOperator() {
        return comparisonOperator;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof DateFilter)) {
            return false;
        }
        DateFilter other = (DateFilter) o;
        return Objects.equals(date, other.date) && comparisonOperator == other.comparisonOperator;
    }

    @Override
    public int hashCode() {
        return Objects.hash(date, comparisonOperator);
    }

    @Override
    public String toString() {
        return "DateFilter{date=" + date + ", comparisonOperator=" + comparisonOperator + "}";
    }
}
