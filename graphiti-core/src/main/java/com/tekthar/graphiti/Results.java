// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: copying helpers for the result classes.

package com.tekthar.graphiti;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class Results {
    private Results() {
    }

    static <T> List<T> list(List<T> values) {
        return values == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(values));
    }
}
