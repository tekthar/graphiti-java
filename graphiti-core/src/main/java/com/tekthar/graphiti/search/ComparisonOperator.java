// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_filters.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

/** How a filter compares a value. */
public enum ComparisonOperator {
    /** {@code =} */
    EQUALS("="),
    /** {@code <>} */
    NOT_EQUALS("<>"),
    /** {@code >} */
    GREATER_THAN(">"),
    /** {@code <} */
    LESS_THAN("<"),
    /** {@code >=} */
    GREATER_THAN_EQUAL(">="),
    /** {@code <=} */
    LESS_THAN_EQUAL("<="),
    /** {@code IS NULL}: the field has no value. The filter's value is ignored. */
    IS_NULL("IS NULL"),
    /** {@code IS NOT NULL}: the field has a value. The filter's value is ignored. */
    IS_NOT_NULL("IS NOT NULL");

    private final String sql;

    ComparisonOperator(String sql) {
        this.sql = sql;
    }

    /** The operator as upstream writes it in queries: {@code =}, {@code <>}, {@code IS NULL} and so on. */
    public String toSql() {
        return sql;
    }
}
