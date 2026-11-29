// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/ontology_utils/entity_types_utils.py and validate_excluded_entity_types in
// graphiti_core/helpers.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.tekthar.graphiti.EntityTypeValidationException;
import com.tekthar.graphiti.llm.ResponseModelSchema;
import com.tekthar.graphiti.prompts.PythonText;
import com.tekthar.graphiti.prompts.ResponseSchema;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Checks for custom entity types.
 *
 * <p>A custom entity (or edge) type is a class, written like any response model of the {@code prompts} package: its
 * {@link JsonClassDescription} plays the part of upstream's Pydantic docstring, and its instance fields are the
 * attributes the LLM extracts, named in snake_case (or by {@code @JsonProperty("name")}). A field is required
 * (Pydantic {@code is_required()}) when it has {@code @JsonProperty(required = true)}; a field that may be
 * {@code null} carries {@code @Nullable}; {@code @JsonPropertyDescription} describes a field; {@link MaxLength} is Pydantic's
 * {@code Field(max_length=n)}. See {@code docs/custom-types.md}.
 */
public final class EntityTypesUtils {
    /**
     * The attribute names an entity type may not use because {@code EntityNode} already has a field of that name
     * (upstream {@code EntityNode.model_fields}).
     */
    public static final Set<String> PROTECTED_ATTRIBUTE_NAMES = Collections.unmodifiableSet(new LinkedHashSet<>(
            Arrays.asList("uuid", "name", "group_id", "labels", "created_at", "name_embedding", "summary",
                    "attributes")));

    private EntityTypesUtils() {
    }

    /**
     * Checks that no custom entity type declares an attribute with a protected name (upstream
     * {@code validate_entity_types}).
     *
     * @return {@code true}
     * @throws EntityTypeValidationException a type uses a protected attribute name
     */
    public static boolean validateEntityTypes(Map<String, Class<?>> entityTypes) {
        if (entityTypes == null) {
            return true;
        }
        for (Map.Entry<String, Class<?>> entry : entityTypes.entrySet()) {
            for (AttributeField field : getFields(entry.getValue())) {
                if (PROTECTED_ATTRIBUTE_NAMES.contains(field.getName())) {
                    throw new EntityTypeValidationException(entry.getKey(), field.getName());
                }
            }
        }
        return true;
    }

    /** {@link #validateExcludedEntityTypes(List, Map)} with no custom types. */
    public static boolean validateExcludedEntityTypes(List<String> excludedEntityTypes) {
        return validateExcludedEntityTypes(excludedEntityTypes, null);
    }

    /**
     * Checks that every excluded type name is {@code Entity} or a custom entity type (upstream
     * {@code validate_excluded_entity_types}).
     *
     * @return {@code true}
     * @throws IllegalArgumentException an excluded name is not an available type (upstream raises {@code ValueError}
     *     with the same message)
     */
    public static boolean validateExcludedEntityTypes(List<String> excludedEntityTypes,
            Map<String, Class<?>> entityTypes) {
        if (excludedEntityTypes == null || excludedEntityTypes.isEmpty()) {
            return true;
        }
        Set<String> availableTypes = new HashSet<>();
        availableTypes.add(DedupHelpers.ENTITY_BASE_LABEL);
        if (entityTypes != null) {
            availableTypes.addAll(entityTypes.keySet());
        }
        Set<String> invalidTypes = new HashSet<>(excludedEntityTypes);
        invalidTypes.removeAll(availableTypes);
        if (!invalidTypes.isEmpty()) {
            TreeSet<String> invalidSorted = new TreeSet<>(PythonText.CODE_POINT_ORDER);
            invalidSorted.addAll(invalidTypes);
            TreeSet<String> availableSorted = new TreeSet<>(PythonText.CODE_POINT_ORDER);
            availableSorted.addAll(availableTypes);
            throw new IllegalArgumentException("Invalid excluded entity types: "
                    + PythonText.repr(new ArrayList<>(invalidSorted)) + ". Available types: "
                    + PythonText.repr(new ArrayList<>(availableSorted)));
        }
        return true;
    }

    /** The type's description ({@link JsonClassDescription}), upstream's {@code __doc__}, or {@code null}. */
    public static String getDescription(Class<?> entityType) {
        Objects.requireNonNull(entityType, "entityType");
        JsonClassDescription description = entityType.getAnnotation(JsonClassDescription.class);
        return description == null ? null : description.value();
    }

    /**
     * The attribute fields of an entity or edge type, as Pydantic's {@code model_fields}: the properties the JSON
     * schema has ({@link ResponseSchema#properties}), superclass first, in declaration order.
     */
    public static List<AttributeField> getFields(Class<?> model) {
        Objects.requireNonNull(model, "model");
        List<AttributeField> fields = new ArrayList<>();
        for (ResponseSchema.Property property : ResponseSchema.properties(model, ResponseModelSchema.NAMING)) {
            MaxLength maxLength = property.getField().getAnnotation(MaxLength.class);
            Integer cap = maxLength != null && maxLength.value() > 0 ? maxLength.value() : null;
            fields.add(new AttributeField(property.getName(), property.isRequired(), cap));
        }
        return fields;
    }

    /** One attribute field of a custom type. */
    public static final class AttributeField {
        private final String name;
        private final boolean required;
        private final Integer maxLength;

        AttributeField(String name, boolean required, Integer maxLength) {
            this.name = name;
            this.required = required;
            this.maxLength = maxLength;
        }

        /** The JSON (snake_case) name. */
        public String getName() {
            return name;
        }

        /** Whether the field has no default (Pydantic {@code is_required()}): {@code @JsonProperty(required = true)}. */
        public boolean isRequired() {
            return required;
        }

        /** An explicit length cap from {@link MaxLength}, or {@code null}. */
        public Integer getMaxLength() {
            return maxLength;
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
