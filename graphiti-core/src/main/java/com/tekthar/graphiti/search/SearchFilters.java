// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_filters.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.utils.Validation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Restricts search results. Immutable; build one with {@link #builder()} or derive one with {@link #toBuilder()}.
 * Each date field takes a list of OR groups, each an AND list: {@code [[a, b], [c]]} means {@code (a AND b) OR c},
 * as upstream. A {@code null} field restricts nothing.
 */
public final class SearchFilters {
    /** A filter that restricts nothing. */
    public static final SearchFilters NONE = new Builder().build();

    private final List<String> nodeLabels;
    private final List<String> edgeTypes;
    private final List<List<DateFilter>> validAt;
    private final List<List<DateFilter>> invalidAt;
    private final List<List<DateFilter>> createdAt;
    private final List<List<DateFilter>> expiredAt;
    private final List<String> edgeUuids;
    private final List<String> edgeSourceNodeUuids;
    private final List<String> edgeTargetNodeUuids;
    private final List<PropertyFilter> propertyFilters;

    private SearchFilters(Builder b) {
        Validation.validateNodeLabels(b.nodeLabels);
        this.nodeLabels = copy(b.nodeLabels);
        this.edgeTypes = copy(b.edgeTypes);
        this.validAt = copyGroups(b.validAt);
        this.invalidAt = copyGroups(b.invalidAt);
        this.createdAt = copyGroups(b.createdAt);
        this.expiredAt = copyGroups(b.expiredAt);
        this.edgeUuids = copy(b.edgeUuids);
        this.edgeSourceNodeUuids = copy(b.edgeSourceNodeUuids);
        this.edgeTargetNodeUuids = copy(b.edgeTargetNodeUuids);
        this.propertyFilters = copy(b.propertyFilters);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A builder pre-filled with this filter's values. */
    public Builder toBuilder() {
        return new Builder().nodeLabels(nodeLabels).edgeTypes(edgeTypes).validAt(validAt).invalidAt(invalidAt)
                .createdAt(createdAt).expiredAt(expiredAt).edgeUuids(edgeUuids)
                .edgeSourceNodeUuids(edgeSourceNodeUuids).edgeTargetNodeUuids(edgeTargetNodeUuids)
                .propertyFilters(propertyFilters);
    }

    /** Only entities with at least one of these labels (and facts between such entities). */
    public List<String> getNodeLabels() {
        return nodeLabels;
    }

    /** Only facts with one of these names. */
    public List<String> getEdgeTypes() {
        return edgeTypes;
    }

    /** Conditions on {@code validAt}. */
    public List<List<DateFilter>> getValidAt() {
        return validAt;
    }

    /** Conditions on {@code invalidAt}. */
    public List<List<DateFilter>> getInvalidAt() {
        return invalidAt;
    }

    /** Conditions on {@code createdAt}. */
    public List<List<DateFilter>> getCreatedAt() {
        return createdAt;
    }

    /** Conditions on {@code expiredAt}. */
    public List<List<DateFilter>> getExpiredAt() {
        return expiredAt;
    }

    /** Only facts with these ids. */
    public List<String> getEdgeUuids() {
        return edgeUuids;
    }

    /** Only facts starting at these entities. */
    public List<String> getEdgeSourceNodeUuids() {
        return edgeSourceNodeUuids;
    }

    /** Only facts ending at these entities. */
    public List<String> getEdgeTargetNodeUuids() {
        return edgeTargetNodeUuids;
    }

    /** Conditions on custom attributes, all of which must hold. */
    public List<PropertyFilter> getPropertyFilters() {
        return propertyFilters;
    }

    private static <T> List<T> copy(List<T> list) {
        return list == null ? null : Collections.unmodifiableList(new ArrayList<>(list));
    }

    private static List<List<DateFilter>> copyGroups(List<? extends List<DateFilter>> groups) {
        if (groups == null) {
            return null;
        }
        List<List<DateFilter>> result = new ArrayList<>(groups.size());
        for (List<DateFilter> group : groups) {
            result.add(Collections.unmodifiableList(new ArrayList<>(group)));
        }
        return Collections.unmodifiableList(result);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof SearchFilters)) {
            return false;
        }
        SearchFilters x = (SearchFilters) o;
        return Objects.equals(nodeLabels, x.nodeLabels) && Objects.equals(edgeTypes, x.edgeTypes)
                && Objects.equals(validAt, x.validAt) && Objects.equals(invalidAt, x.invalidAt)
                && Objects.equals(createdAt, x.createdAt) && Objects.equals(expiredAt, x.expiredAt)
                && Objects.equals(edgeUuids, x.edgeUuids) && Objects.equals(edgeSourceNodeUuids, x.edgeSourceNodeUuids)
                && Objects.equals(edgeTargetNodeUuids, x.edgeTargetNodeUuids)
                && Objects.equals(propertyFilters, x.propertyFilters);
    }

    @Override
    public int hashCode() {
        return Objects.hash(nodeLabels, edgeTypes, validAt, invalidAt, createdAt, expiredAt, edgeUuids,
                edgeSourceNodeUuids, edgeTargetNodeUuids, propertyFilters);
    }

    @Override
    public String toString() {
        return "SearchFilters{nodeLabels=" + nodeLabels + ", edgeTypes=" + edgeTypes + ", validAt=" + validAt
                + ", invalidAt=" + invalidAt + ", createdAt=" + createdAt + ", expiredAt=" + expiredAt
                + ", edgeUuids=" + edgeUuids + ", edgeSourceNodeUuids=" + edgeSourceNodeUuids
                + ", edgeTargetNodeUuids=" + edgeTargetNodeUuids + ", propertyFilters=" + propertyFilters + "}";
    }

    /** Builds {@link SearchFilters}. */
    public static final class Builder {
        private List<String> nodeLabels;
        private List<String> edgeTypes;
        private List<? extends List<DateFilter>> validAt;
        private List<? extends List<DateFilter>> invalidAt;
        private List<? extends List<DateFilter>> createdAt;
        private List<? extends List<DateFilter>> expiredAt;
        private List<String> edgeUuids;
        private List<String> edgeSourceNodeUuids;
        private List<String> edgeTargetNodeUuids;
        private List<PropertyFilter> propertyFilters;

        public Builder nodeLabels(List<String> value) {
            this.nodeLabels = value;
            return this;
        }

        public Builder edgeTypes(List<String> value) {
            this.edgeTypes = value;
            return this;
        }

        public Builder validAt(List<? extends List<DateFilter>> value) {
            this.validAt = value;
            return this;
        }

        public Builder invalidAt(List<? extends List<DateFilter>> value) {
            this.invalidAt = value;
            return this;
        }

        public Builder createdAt(List<? extends List<DateFilter>> value) {
            this.createdAt = value;
            return this;
        }

        public Builder expiredAt(List<? extends List<DateFilter>> value) {
            this.expiredAt = value;
            return this;
        }

        public Builder edgeUuids(List<String> value) {
            this.edgeUuids = value;
            return this;
        }

        public Builder edgeSourceNodeUuids(List<String> value) {
            this.edgeSourceNodeUuids = value;
            return this;
        }

        public Builder edgeTargetNodeUuids(List<String> value) {
            this.edgeTargetNodeUuids = value;
            return this;
        }

        public Builder propertyFilters(List<PropertyFilter> value) {
            this.propertyFilters = value;
            return this;
        }

        /**
         * Builds the filter.
         *
         * @throws com.tekthar.graphiti.NodeLabelValidationException a node label is not a safe identifier
         */
        public SearchFilters build() {
            return new SearchFilters(this);
        }
    }
}
