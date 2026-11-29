// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Core.Tests/Graphiti/GraphitiFakes.cs (LengthCrossEncoder).

package com.tekthar.graphiti;

import com.tekthar.graphiti.crossencoder.CrossEncoderClient;
import com.tekthar.graphiti.crossencoder.RankedPassage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** A reranker that scores by passage length. */
final class LengthCrossEncoder extends CrossEncoderClient {
    @Override
    public List<RankedPassage> rank(String query, List<String> passages, CancellationToken cancellationToken) {
        List<RankedPassage> ranked = new ArrayList<>();
        for (String p : passages) {
            ranked.add(new RankedPassage(p, p.length()));
        }
        ranked.sort(Comparator.comparingDouble(RankedPassage::getScore).reversed());
        return ranked;
    }
}
