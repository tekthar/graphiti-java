// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/GraphitiNet.Parity.Tests/RecordingTests.cs (no upstream counterpart).

package com.tekthar.graphiti.parity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RecordingTest {
    @ParameterizedTest
    @ValueSource(strings = {"customer-support", "arabic", "customer-support-bulk"})
    void keysComputedInJavaMatchThePythonRecorder(String dataset) {
        Recording recording = Recording.load(dataset);

        assertFalse(recording.calls().isEmpty());
        for (Map.Entry<String, Recording.RecordedCall> call : recording.calls().entrySet()) {
            assertEquals(call.getKey(), Recording.keyOfPairs(call.getValue().messages));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"customer-support", "arabic", "customer-support-bulk"})
    void embeddingsDecodeToTheRecordedSize(String dataset) {
        Recording recording = Recording.load(dataset);

        assertFalse(recording.embeddings().isEmpty());
        for (float[] v : recording.embeddings().values()) {
            assertEquals(recording.embeddingDim(), v.length);
        }
    }
}
