// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

import java.util.stream.Collectors;

/** Formats values the way Python's {@code str()} does, so error messages match upstream. */
final class PythonFormat {
    private PythonFormat() {
    }

    static String list(Iterable<String> items) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String item : items) {
            parts.add("'" + item + "'");
        }
        return parts.stream().collect(Collectors.joining(", ", "[", "]"));
    }
}
