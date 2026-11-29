// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: checks that the differential comparison rejects what it should.

package com.tekthar.graphiti.maintenance;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DifferentialFixtureTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static boolean same(String json, Object actual) throws Exception {
        JsonNode expected = MAPPER.readTree(json);
        return DifferentialFixture.same(expected, actual, 0, new String[1]);
    }

    @Test
    void comparesValuesStrictly() throws Exception {
        assertTrue(same("[1, \"a\", null]", Arrays.asList(1L, "a", null)));
        assertFalse(same("[1, \"a\"]", Arrays.asList(2L, "a")));
        assertFalse(same("[1.0]", Collections.singletonList(1L)));
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("b", 1L);
        map.put("a", 2L);
        assertTrue(same("{\"b\": 1, \"a\": 2}", map));
        assertFalse(same("{\"a\": 2, \"b\": 1}", map));
        assertTrue(same("{\"$set\": [\"x\", \"y\"]}", Arrays.asList("y", "x")));
        assertFalse(same("{\"$set\": [\"x\"]}", Arrays.asList("y")));
        OffsetDateTime t = OffsetDateTime.of(2024, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        assertTrue(same("{\"$dt\": \"2024-01-01T00:00:00+00:00\"}", t));
        assertFalse(same("{\"$dt\": \"2024-01-01T01:00:00+01:00\"}", t));
        assertTrue(same("{\"$dt\": \"2024-01-01T00:00:00\"}", t));
        assertFalse(same("null", t));
    }
}
