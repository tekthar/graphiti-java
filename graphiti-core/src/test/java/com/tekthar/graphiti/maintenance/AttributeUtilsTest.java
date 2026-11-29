// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/utils/maintenance/test_attribute_utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.tekthar.graphiti.prompts.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AttributeUtilsTest {
    private static final int MAX = AttributeUtils.DEFAULT_ATTRIBUTE_MAX_LENGTH;

    static final class Person {
        @JsonPropertyDescription("Phone numbers, comma-separated, with type tag where known")
        @Nullable
        String phones;

        @JsonPropertyDescription("Industry sector")
        @Nullable
        String industry;

        @MaxLength(2000)
        @JsonPropertyDescription("Long-form description")
        @Nullable
        String description;

        @JsonPropertyDescription("Alternate names")
        @Nullable
        List<String> aliases;
    }

    static final class Mixed {
        @Nullable
        Double amount;

        @Nullable
        String notes;
    }

    static final class StrictPerson {
        @JsonProperty(required = true)
        @JsonPropertyDescription("Full legal name")
        String fullName;
    }

    private static Map<String, Object> d(Object... entries) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) {
            map.put((String) entries[i], entries[i + 1]);
        }
        return map;
    }

    private static String x(int n) {
        return "x".repeat(n);
    }

    private static AttributeUtils.CappedAttributes cap(Map<String, Object> response) {
        return AttributeUtils.capStringAttributes(response, Person.class);
    }

    @Test
    void shortStringPassesThrough() {
        Map<String, Object> response = d("phones", "415-555-0142", "industry", "SaaS");
        AttributeUtils.CappedAttributes result = cap(response);
        assertEquals(response, result.getAttributes());
        assertTrue(result.getDropped().isEmpty());
    }

    @Test
    void overlongStringDropped() {
        AttributeUtils.CappedAttributes result = cap(d("phones", x(MAX * 10), "industry", "SaaS"));
        assertFalse(result.getAttributes().containsKey("phones"));
        assertEquals("SaaS", result.getAttributes().get("industry"));
        assertEquals(Collections.singleton("phones"), result.getDropped());
    }

    @Test
    void explicitMaxLengthHonoredAndEnforced() {
        String longDesc = "a".repeat(1500);
        assertEquals(longDesc, cap(d("description", longDesc)).getAttributes().get("description"));

        AttributeUtils.CappedAttributes result = cap(d("description", "a".repeat(2500)));
        assertTrue(result.getAttributes().isEmpty());
        assertEquals(Collections.singleton("description"), result.getDropped());
    }

    @Test
    void nonStringAndNullFieldsPassThrough() {
        Map<String, Object> response = d("amount", 42.5, "notes", "short note");
        assertEquals(response, AttributeUtils.capStringAttributes(response, Mixed.class).getAttributes());
        assertEquals(d("industry", null), cap(d("industry", null)).getAttributes());
    }

    @Test
    void listWithOneOverlongElementDropsField() {
        AttributeUtils.CappedAttributes result = cap(d("aliases", Arrays.asList("Sammy", x(MAX + 1), "Sam R.")));
        assertTrue(result.getAttributes().isEmpty());
        assertEquals(Collections.singleton("aliases"), result.getDropped());
    }

    @Test
    void listAggregateLengthCaught() {
        List<Object> items = new ArrayList<>(
                Collections.nCopies(AttributeUtils.LIST_TOTAL_LENGTH_MULTIPLIER + 2, x(MAX - 1)));
        ListLogger logger = new ListLogger();
        AttributeUtils.CappedAttributes result = AttributeUtils.capStringAttributes(d("aliases", items), Person.class,
                MAX, "extract_nodes.extract_attributes", "node-uuid", "tenant-x", logger.logger);

        assertTrue(result.getAttributes().isEmpty());
        assertEquals(Collections.singleton("aliases"), result.getDropped());
        List<ListLogger.Entry> entries = logger.matching("attribute_length_cap_exceeded");
        assertEquals(1, entries.size());
        ListLogger.Entry entry = entries.get(0);
        assertEquals("INFO", entry.level);
        assertTrue(entry.message.contains("reason=aggregate"));
        assertTrue(entry.message.contains(
                "length=" + (MAX - 1) * (AttributeUtils.LIST_TOTAL_LENGTH_MULTIPLIER + 2)));
        assertTrue(entry.message.contains("cap=" + MAX * AttributeUtils.LIST_TOTAL_LENGTH_MULTIPLIER));
    }

    @Test
    void listShortPassesThrough() {
        Map<String, Object> response = d("aliases", Arrays.asList("Sammy", "Sam R.", "S. Rivera"));
        assertEquals(response, cap(response).getAttributes());
    }

    @Test
    void requiredFieldOvercapKeptWithWarning() {
        String bleed = x(MAX + 50);
        ListLogger logger = new ListLogger();
        AttributeUtils.CappedAttributes result = AttributeUtils.capStringAttributes(d("full_name", bleed),
                StrictPerson.class, MAX, "extract_nodes.extract_attributes", "abc-123", "tenant-x", logger.logger);

        assertEquals(d("full_name", bleed), result.getAttributes());
        assertTrue(result.getDropped().isEmpty());
        List<ListLogger.Entry> matching = logger.matching("attribute_length_cap_skipped_required");
        assertFalse(matching.isEmpty());
        for (ListLogger.Entry e : matching) {
            assertEquals("WARN", e.level);
        }
    }

    @Test
    void logsInfoOnDropWithUuidAndGroupIdNoValues() {
        ListLogger logger = new ListLogger();
        AttributeUtils.capStringAttributes(d("phones", "Sam Rivera" + x(MAX)), Person.class, MAX,
                "extract_nodes.extract_attributes", "abc-123-uuid", "tenant-x", logger.logger);

        List<ListLogger.Entry> matching = logger.matching("attribute_length_cap_exceeded");
        assertFalse(matching.isEmpty());
        for (ListLogger.Entry e : matching) {
            assertEquals("INFO", e.level);
            assertFalse(e.message.contains("Sam Rivera"));
        }
        assertTrue(matching.stream().anyMatch(e -> e.message.contains("phones") && e.message.contains("abc-123-uuid")
                && e.message.contains("tenant-x") && e.message.contains("reason=per_item")));
    }

    @Test
    void envVarOverridesDefaultButExplicitMaxLengthWins() {
        withEnv("50", () -> {
            AttributeUtils.CappedAttributes result = cap(d("phones", x(100)));
            assertTrue(result.getAttributes().isEmpty());
            assertEquals(Collections.singleton("phones"), result.getDropped());

            String longDesc = "a".repeat(1500);
            assertEquals(d("description", longDesc), cap(d("description", longDesc)).getAttributes());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-number", "0", "-10", "   ", ""})
    void envVarInvalidFallsBackToDefault(String value) {
        withEnv(value, () -> {
            AttributeUtils.CappedAttributes result = cap(d("phones", x(100)));
            assertEquals(d("phones", x(100)), result.getAttributes());
            assertTrue(result.getDropped().isEmpty());
        });
    }

    @Test
    void invalidEnvWarningDedupsAcrossCalls() {
        String value = "garbage-" + UUID.randomUUID();
        withEnv(value, () -> {
            ListLogger logger = new ListLogger();
            for (int i = 0; i < 5; i++) {
                AttributeUtils.capStringAttributes(d("phones", x(50)), Person.class, MAX, "", "", "", logger.logger);
            }
            long warnings = logger.entries.stream()
                    .filter(e -> e.level.equals("WARN") && e.message.contains("GRAPHITI_ATTRIBUTE_MAX_LENGTH"))
                    .count();
            assertEquals(1, warnings);
        });
    }

    @Test
    void applyOverlayKeepsPriorForOmittedAndDroppedFields() {
        Map<String, Object> prior = d("phones", "415-555-0142", "industry", "Software");
        AttributeUtils.CappedAttributes result = AttributeUtils.applyCappedAttributes(d("phones", x(MAX + 1)),
                Person.class, prior, AttributeUtils.MergeMode.OVERLAY);
        assertEquals("415-555-0142", result.getAttributes().get("phones"));
        assertEquals("Software", result.getAttributes().get("industry"));
        assertEquals(Collections.singleton("phones"), result.getDropped());
    }

    @Test
    void applyOverlayLegitimateUpdatePassesThrough() {
        Map<String, Object> prior = d("phones", "415-555-0142", "industry", "Software");
        AttributeUtils.CappedAttributes result = AttributeUtils.applyCappedAttributes(d("industry", "SaaS"),
                Person.class, prior, AttributeUtils.MergeMode.OVERLAY);
        assertEquals(d("phones", "415-555-0142", "industry", "SaaS"), result.getAttributes());
        assertTrue(result.getDropped().isEmpty());
    }

    @Test
    void applyOverlayPreservesPriorNonNullForExtractedNulls() {
        AttributeUtils.CappedAttributes result = AttributeUtils.applyCappedAttributes(
                d("phones", null, "industry", null), Person.class, d("phones", "415-555-0142"),
                AttributeUtils.MergeMode.OVERLAY);
        assertEquals(d("phones", "415-555-0142", "industry", null), result.getAttributes());
        assertTrue(result.getDropped().isEmpty());
    }

    @Test
    void applyReplaceClearsOmittedButPreservesDropped() {
        Map<String, Object> prior = d("phones", "415-555-0142", "industry", "Software");
        AttributeUtils.CappedAttributes result = AttributeUtils.applyCappedAttributes(d("phones", x(MAX + 1)),
                Person.class, prior, AttributeUtils.MergeMode.REPLACE);
        assertEquals("415-555-0142", result.getAttributes().get("phones"));
        assertFalse(result.getAttributes().containsKey("industry"));
        assertEquals(Collections.singleton("phones"), result.getDropped());
    }

    @Test
    void applyReplaceLegitimateUpdateReplacesPriorAndClearsOmitted() {
        Map<String, Object> prior = d("phones", "415-555-0142", "industry", "Software");
        AttributeUtils.CappedAttributes result = AttributeUtils.applyCappedAttributes(d("industry", "SaaS"),
                Person.class, prior, AttributeUtils.MergeMode.REPLACE);
        assertEquals(d("industry", "SaaS"), result.getAttributes());
        assertTrue(result.getDropped().isEmpty());
    }

    @Test
    void applyReplacePreservesPriorNonNullForExtractedNulls() {
        Map<String, Object> prior = d("phones", "415-555-0142", "description", "prior");
        AttributeUtils.CappedAttributes result = AttributeUtils.applyCappedAttributes(
                d("phones", null, "industry", null), Person.class, prior, AttributeUtils.MergeMode.REPLACE);
        assertEquals(d("phones", "415-555-0142", "industry", null), result.getAttributes());
        assertTrue(result.getDropped().isEmpty());
    }

    private static void withEnv(String value, Runnable action) {
        java.util.function.Function<String, String> previous = AttributeUtils.environment;
        AttributeUtils.environment = name -> AttributeUtils.MAX_LENGTH_ENVIRONMENT_VARIABLE.equals(name) ? value
                : previous.apply(name);
        try {
            action.run();
        } finally {
            AttributeUtils.environment = previous;
        }
    }
}
