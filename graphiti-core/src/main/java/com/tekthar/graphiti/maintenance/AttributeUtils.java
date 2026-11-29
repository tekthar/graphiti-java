// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/attribute_utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.driver.inprocess.JsonValues;
import com.tekthar.graphiti.prompts.PythonText;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.helpers.NOPLogger;

/**
 * Length caps on LLM-extracted string attributes, which guard against the model dumping reasoning or schema text into
 * free-form fields (upstream {@code attribute_utils}).
 */
public final class AttributeUtils {
    /** Upstream {@code DEFAULT_ATTRIBUTE_MAX_LENGTH}: the default cap on a string attribute value. */
    public static final int DEFAULT_ATTRIBUTE_MAX_LENGTH = 250;

    /**
     * Upstream {@code LIST_TOTAL_LENGTH_MULTIPLIER}: a list of strings may hold at most this many times the per-item
     * cap in total.
     */
    public static final int LIST_TOTAL_LENGTH_MULTIPLIER = 8;

    /** The environment variable that overrides {@link #DEFAULT_ATTRIBUTE_MAX_LENGTH}. */
    public static final String MAX_LENGTH_ENVIRONMENT_VARIABLE = "GRAPHITI_ATTRIBUTE_MAX_LENGTH";

    // One warning per distinct bad value, as upstream's _warned_invalid_env.
    private static final Set<String> WARNED_INVALID_ENV = ConcurrentHashMap.newKeySet();

    // Reads environment variables; tests replace it, since Java cannot set them.
    static volatile Function<String, String> environment = System::getenv;

    private AttributeUtils() {
    }

    /** How {@link #applyCappedAttributes} merges capped LLM output with prior attributes. */
    public enum MergeMode {
        /**
         * Node attributes: prior values overlaid by kept fields. Fields the LLM omitted or the cap dropped keep their
         * prior values.
         */
        OVERLAY,

        /**
         * Edge attributes: kept fields replace the prior attributes, but cap-dropped fields are restored from prior.
         * Fields the LLM omitted are cleared.
         */
        REPLACE
    }

    /** Attribute values after capping, and the names of the fields the cap dropped. */
    public static final class CappedAttributes {
        private final Map<String, Object> attributes;
        private final Set<String> dropped;

        CappedAttributes(Map<String, Object> attributes, Set<String> dropped) {
            this.attributes = attributes;
            this.dropped = dropped;
        }

        /** The kept (or merged) attributes, in order. Mutable. */
        public Map<String, Object> getAttributes() {
            return attributes;
        }

        /** The names of the dropped fields. */
        public Set<String> getDropped() {
            return dropped;
        }
    }

    /** {@link #capStringAttributes(Map, Class, int, String, String, String, Logger)} with the defaults. */
    public static CappedAttributes capStringAttributes(Map<String, Object> response, Class<?> model) {
        return capStringAttributes(response, model, DEFAULT_ATTRIBUTE_MAX_LENGTH, "", "", "", null);
    }

    /**
     * Drops string (or list-of-string) attributes whose value exceeds a length cap (upstream
     * {@code cap_string_attributes}).
     *
     * <p>The cap is the field's {@link MaxLength} if it has one, otherwise {@code GRAPHITI_ATTRIBUTE_MAX_LENGTH} if that
     * holds a positive integer, otherwise {@code defaultMaxLength}. Lists are capped per item and in total (cap ×
     * {@link #LIST_TOTAL_LENGTH_MULTIPLIER}). Lengths count code points, as Python's {@code len}. Other values pass
     * through.
     *
     * <p>A required field (no default) keeps an over-cap value, with a warning, because dropping it would fail
     * validation of the whole response.
     *
     * <p>Logs name the entity id and group, never values.
     *
     * @param response the LLM's attribute values
     * @param model the entity or edge type
     * @param defaultMaxLength the cap when neither the field nor the environment sets one
     * @param promptName for logs
     * @param entityUuid for logs
     * @param groupId for logs
     * @param logger where to log; {@code null} for nowhere
     * @return the kept fields, in response order, and the names of the dropped ones
     */
    public static CappedAttributes capStringAttributes(Map<String, Object> response, Class<?> model,
            int defaultMaxLength, String promptName, String entityUuid, String groupId, Logger logger) {
        Objects.requireNonNull(response, "response");
        Objects.requireNonNull(model, "model");
        Logger log = logger == null ? NOPLogger.NOP_LOGGER : logger;
        int effectiveDefault = resolveDefaultMaxLength(defaultMaxLength, log);
        Map<String, EntityTypesUtils.AttributeField> fields = new LinkedHashMap<>();
        for (EntityTypesUtils.AttributeField field : EntityTypesUtils.getFields(model)) {
            fields.put(field.getName(), field);
        }
        Map<String, Object> kept = new LinkedHashMap<>();
        Set<String> dropped = new LinkedHashSet<>();
        String logGroupId = orUnknown(groupId);
        String logEntityUuid = orUnknown(entityUuid);
        String logPrompt = promptName == null ? "" : promptName;
        for (Map.Entry<String, Object> entry : response.entrySet()) {
            String fieldName = entry.getKey();
            Object value = entry.getValue();
            EntityTypesUtils.AttributeField field = fields.get(fieldName);
            int maxLen = field != null && field.getMaxLength() != null ? field.getMaxLength() : effectiveDefault;
            CapCheck check = checkValueAgainstCap(value, maxLen);
            if (!check.exceeded) {
                kept.put(fieldName, value);
                continue;
            }
            if (field != null && field.isRequired()) {
                MaintenanceLog.attributeCapSkippedRequired(log, logPrompt, logGroupId, logEntityUuid, fieldName,
                        check.reason, check.observedLength, check.breachedCap);
                kept.put(fieldName, value);
                continue;
            }
            MaintenanceLog.attributeCapExceeded(log, logPrompt, logGroupId, logEntityUuid, fieldName, check.reason,
                    check.observedLength, check.breachedCap);
            dropped.add(fieldName);
        }
        return new CappedAttributes(kept, dropped);
    }

    /** {@link #applyCappedAttributes(Map, Class, Map, MergeMode, int, String, String, String, Logger)} with defaults. */
    public static CappedAttributes applyCappedAttributes(Map<String, Object> response, Class<?> model,
            Map<String, Object> priorAttributes, MergeMode mergeMode) {
        return applyCappedAttributes(response, model, priorAttributes, mergeMode, DEFAULT_ATTRIBUTE_MAX_LENGTH, "", "",
                "", null);
    }

    /**
     * Caps the LLM response with {@link #capStringAttributes} and merges it with the prior attributes per
     * {@code mergeMode} (upstream {@code apply_capped_attributes}). An explicit {@code null} from the LLM keeps a
     * non-null prior value; with no prior value the null is kept.
     *
     * @return the merged attributes and the names of the dropped fields
     */
    public static CappedAttributes applyCappedAttributes(Map<String, Object> response, Class<?> model,
            Map<String, Object> priorAttributes, MergeMode mergeMode, int defaultMaxLength, String promptName,
            String entityUuid, String groupId, Logger logger) {
        Objects.requireNonNull(priorAttributes, "priorAttributes");
        Objects.requireNonNull(mergeMode, "mergeMode");
        CappedAttributes capped = capStringAttributes(response, model, defaultMaxLength, promptName, entityUuid,
                groupId, logger);

        Map<String, Object> kept = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : capped.getAttributes().entrySet()) {
            String field = entry.getKey();
            Object value = entry.getValue();
            boolean keepPrior = PythonText.normalize(value) == null && priorAttributes.containsKey(field)
                    && PythonText.normalize(priorAttributes.get(field)) != null;
            kept.put(field, keepPrior ? priorAttributes.get(field) : value);
        }

        Map<String, Object> merged;
        if (mergeMode == MergeMode.OVERLAY) {
            merged = new LinkedHashMap<>(priorAttributes);
            merged.putAll(kept);
        } else {
            merged = kept;
            for (String field : capped.getDropped()) {
                if (priorAttributes.containsKey(field)) {
                    merged.put(field, priorAttributes.get(field));
                }
            }
        }
        return new CappedAttributes(merged, capped.getDropped());
    }

    /**
     * Reads an LLM attribute response (a JSON object) into attribute values, keeping key order: strings, longs,
     * doubles (a number with a fraction or exponent, as Python's {@code json.loads}), booleans, nulls, lists and maps.
     * A response that is not an object yields no attributes.
     */
    public static Map<String, Object> fromJsonResponse(JsonNode response) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (response == null || !response.isObject()) {
            return result;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = response.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            result.put(field.getKey(), JsonValues.fromNode(field.getValue()));
        }
        return result;
    }

    private static String orUnknown(String value) {
        return value == null || value.isEmpty() ? "<unknown>" : value;
    }

    private static int resolveDefaultMaxLength(int defaultMaxLength, Logger logger) {
        String raw = environment.apply(MAX_LENGTH_ENVIRONMENT_VARIABLE);
        if (raw == null || PythonText.strip(raw).isEmpty()) {
            return defaultMaxLength;
        }
        // As Python's int(): surrounding whitespace and a sign are allowed.
        try {
            int parsed = Integer.parseInt(PythonText.strip(raw));
            if (parsed > 0) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // Fall through to the warning.
        }
        if (WARNED_INVALID_ENV.add(raw)) {
            MaintenanceLog.invalidAttributeMaxLength(logger, MAX_LENGTH_ENVIRONMENT_VARIABLE, PythonText.repr(raw),
                    defaultMaxLength);
        }
        return defaultMaxLength;
    }

    private static final class CapCheck {
        final boolean exceeded;
        final String reason;
        final int observedLength;
        final int breachedCap;

        CapCheck(boolean exceeded, String reason, int observedLength, int breachedCap) {
            this.exceeded = exceeded;
            this.reason = reason;
            this.observedLength = observedLength;
            this.breachedCap = breachedCap;
        }
    }

    private static CapCheck checkValueAgainstCap(Object value, int maxLen) {
        value = PythonText.normalize(value);
        if (value instanceof String) {
            int length = PythonText.codePointLength((String) value);
            return length > maxLen ? new CapCheck(true, "per_item", length, maxLen)
                    : new CapCheck(false, "ok", 0, maxLen);
        }
        if (value != null && PythonText.mappingEntries(value) == null) {
            List<Object> items = PythonText.sequenceItems(value);
            if (items != null) {
                int maxItem = 0;
                int total = 0;
                for (Object item : items) {
                    Object normalized = PythonText.normalize(item);
                    if (normalized instanceof String) {
                        int length = PythonText.codePointLength((String) normalized);
                        maxItem = Math.max(maxItem, length);
                        total += length;
                    }
                }
                if (maxItem > maxLen) {
                    return new CapCheck(true, "per_item", maxItem, maxLen);
                }
                int aggregateCap = maxLen * LIST_TOTAL_LENGTH_MULTIPLIER;
                if (total > aggregateCap) {
                    return new CapCheck(true, "aggregate", total, aggregateCap);
                }
            }
        }
        return new CapCheck(false, "ok", 0, maxLen);
    }
}
