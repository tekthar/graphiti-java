// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: upstream keys its edge type map by tuple[str, str], graphiti-net by (string Source,
// string Target).

package com.tekthar.graphiti.maintenance;

import java.util.Objects;

/**
 * A key of an edge type map: the source and target entity labels a custom edge type may join. Upstream's
 * {@code edge_type_map} is {@code dict[tuple[str, str], list[str]]}; here it is a {@code Map<EdgeTypeSignature,
 * List<String>>}. Iteration order matters (it orders the signatures shown to the LLM), so use a
 * {@link java.util.LinkedHashMap}.
 */
public final class EdgeTypeSignature {
    private final String source;
    private final String target;

    public EdgeTypeSignature(String source, String target) {
        this.source = Objects.requireNonNull(source, "source");
        this.target = Objects.requireNonNull(target, "target");
    }

    /** The signature (source, target). */
    public static EdgeTypeSignature of(String source, String target) {
        return new EdgeTypeSignature(source, target);
    }

    /** The source entity label. */
    public String getSource() {
        return source;
    }

    /** The target entity label. */
    public String getTarget() {
        return target;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof EdgeTypeSignature)) {
            return false;
        }
        EdgeTypeSignature other = (EdgeTypeSignature) o;
        return source.equals(other.source) && target.equals(other.target);
    }

    @Override
    public int hashCode() {
        return 31 * source.hashCode() + target.hashCode();
    }

    @Override
    public String toString() {
        return "('" + source + "', '" + target + "')";
    }
}
