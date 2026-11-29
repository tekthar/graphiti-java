// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Prompts/ResponseSchema.cs (a graphiti-net addition).

package com.tekthar.graphiti.prompts;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedArrayType;
import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * JSON schemas for response models, shaped like Pydantic's {@code model_json_schema()}. Upstream appends
 * {@code json.dumps(response_model.model_json_schema())} to the prompt and passes the schema to providers' structured
 * output, so the schema text is part of the prompt.
 *
 * <p>The schema of a class is
 * {@code {"$defs": ..., "description": ..., "properties": ..., "required": [...], "title": ..., "type": "object"}}:
 *
 * <ul>
 *   <li>{@code title} is the class's {@link SchemaTitle} or its simple name; each property's {@code title} is its JSON
 *       name in Python title case with underscores as spaces ({@code entity_type_id} becomes {@code Entity Type Id}),
 *       except that a property whose schema is a reference to a class or enum has no title, as in Pydantic.
 *   <li>{@code description} comes from {@link JsonClassDescription} on the class or {@link JsonPropertyDescription}
 *       on the field, and is left out when there is none.
 *   <li>Properties are the class's instance fields, superclass fields first, each class's fields in declaration
 *       order; {@code static}, {@code transient} and {@link JsonIgnore} fields are left out. A property's JSON name is
 *       its {@link JsonProperty#value()}, else the naming strategy's translation of the field name, else the field
 *       name.
 *   <li>A property is required when it has {@code @JsonProperty(required = true)}. A property marked
 *       {@link Nullable} (or any runtime annotation named {@code Nullable}) is
 *       {@code {"anyOf": [schema, {"type": "null"}]}} and, unless required, has {@code "default": null}.
 *       {@link JsonProperty#defaultValue()}, read as JSON, sets {@code default} explicitly. Other defaults (Pydantic's
 *       {@code default_factory}, a Java initializer) are not in the schema, as with Pydantic.
 *   <li>Nested classes and enums go in {@code $defs} and are referenced with {@code {"$ref": "#/$defs/Name"}}.
 *   <li>Keys are sorted alphabetically at every level except inside {@code properties} and {@code default}, as
 *       Pydantic sorts them.
 * </ul>
 *
 * <p>Type mapping: {@link String} and {@code char} are {@code string}; {@code boolean} is {@code boolean}; integral
 * types and {@link BigInteger} are {@code integer}; {@code float}, {@code double} and {@link BigDecimal} are
 * {@code number}; {@link OffsetDateTime}, {@link ZonedDateTime}, {@link Instant} and {@link LocalDateTime} are strings
 * with {@code format: date-time}; {@link LocalDate} is {@code date}; {@link LocalTime} and {@link OffsetTime} are
 * {@code time}; {@link Duration} is {@code duration}; {@link UUID} is {@code uuid}; enums are
 * {@code {"enum": [names], "title": ..., "type": "string"}} (a constant's {@link JsonProperty#value()} or its name);
 * maps are {@code {"additionalProperties": ..., "type": "object"}}; other iterables and arrays are
 * {@code {"items": ..., "type": "array"}}; {@link Object} and {@link JsonNode} are {@code {}} (any value).
 *
 * <p>For the built-in response models the output is identical to upstream's (the tests compare it with
 * {@code model_json_schema()} output from Pydantic). Pydantic features with no Java counterpart (constraints such as
 * {@code min_length}, {@code Literal} types, custom {@code json_schema_extra}) are not reproduced.
 */
public final class ResponseSchema {
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final ObjectMapper DEFAULT_PARSER = new ObjectMapper();

    private ResponseSchema() {
    }

    /** {@link #generate(Class, PropertyNamingStrategies.NamingBase)} without a naming strategy. */
    public static ObjectNode generate(Class<?> modelType) {
        return generate(modelType, null);
    }

    /**
     * Generates the Pydantic-shaped JSON schema of a response model type.
     *
     * @param modelType a class
     * @param naming names fields that have no {@link JsonProperty#value()}; {@code null} keeps field names
     * @return a new schema
     */
    public static ObjectNode generate(Class<?> modelType, PropertyNamingStrategies.NamingBase naming) {
        Objects.requireNonNull(modelType, "modelType");
        Generator generator = new Generator(naming);
        ObjectNode schema = generator.modelSchema(modelType);
        if (!generator.defs.isEmpty()) {
            ObjectNode defs = NODES.objectNode();
            for (Map.Entry<String, ObjectNode> def : generator.defs.entrySet()) {
                defs.set(def.getKey(), def.getValue());
            }
            schema.set("$defs", defs);
        }
        return sortObject(schema, null);
    }

    /** {@link #toPromptJson(Class, PropertyNamingStrategies.NamingBase)} without a naming strategy. */
    public static String toPromptJson(Class<?> modelType) {
        return toPromptJson(modelType, null);
    }

    /**
     * The schema as upstream puts it in the prompt: {@code json.dumps(response_model.model_json_schema())}, which
     * escapes non-ASCII characters.
     */
    public static String toPromptJson(Class<?> modelType, PropertyNamingStrategies.NamingBase naming) {
        return PromptHelpers.toPromptJson(generate(modelType, naming), true, null);
    }

    /** The title of a model or enum type: its {@link SchemaTitle}, or its simple name. */
    public static String title(Class<?> type) {
        SchemaTitle title = type.getAnnotation(SchemaTitle.class);
        return title != null && !title.value().isEmpty() ? title.value() : type.getSimpleName();
    }

    /** The title Pydantic gives a field: {@code name.title().replace('_', ' ')}. */
    public static String fieldTitle(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        boolean previousIsLetter = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetter(c)) {
                sb.append(previousIsLetter ? Character.toLowerCase(c) : Character.toUpperCase(c));
                previousIsLetter = true;
            } else {
                sb.append(c == '_' ? ' ' : c);
                previousIsLetter = false;
            }
        }
        return sb.toString().trim();
    }

    /**
     * Checks a JSON value against a response model the way Pydantic validation would for presence and nulls: every
     * required property is present, and no property that is not {@link Nullable} is {@code null}. Nested models,
     * lists and maps are checked too. Type mismatches are left to the deserializer.
     *
     * @param value the JSON value
     * @param modelType the response model
     * @param naming the naming strategy the schema uses
     * @throws IllegalArgumentException the value does not match, with a message naming the property
     */
    public static void validate(JsonNode value, Class<?> modelType, PropertyNamingStrategies.NamingBase naming) {
        Objects.requireNonNull(modelType, "modelType");
        validateModel(value, modelType, naming, modelType.getSimpleName(), new HashSet<>());
    }

    /** The properties of a model type, in schema order. */
    public static List<Property> properties(Class<?> modelType, PropertyNamingStrategies.NamingBase naming) {
        Deque<Class<?>> hierarchy = new ArrayDeque<>();
        for (Class<?> t = modelType; t != null && t != Object.class; t = t.getSuperclass()) {
            hierarchy.push(t);
        }
        List<Property> properties = new ArrayList<>();
        for (Class<?> t : hierarchy) {
            for (Field field : t.getDeclaredFields()) {
                int modifiers = field.getModifiers();
                if (Modifier.isStatic(modifiers) || Modifier.isTransient(modifiers) || field.isSynthetic()) {
                    continue;
                }
                JsonIgnore ignore = field.getAnnotation(JsonIgnore.class);
                if (ignore != null && ignore.value()) {
                    continue;
                }
                properties.add(new Property(field, jsonName(field, naming)));
            }
        }
        return properties;
    }

    /** A response-model property: a field and how the schema sees it. */
    public static final class Property {
        private final Field field;
        private final String name;

        Property(Field field, String name) {
            this.field = field;
            this.name = name;
        }

        /** The Java field. */
        public Field getField() {
            return field;
        }

        /** The JSON name. */
        public String getName() {
            return name;
        }

        /** Whether the property must be present ({@code @JsonProperty(required = true)}). */
        public boolean isRequired() {
            JsonProperty property = field.getAnnotation(JsonProperty.class);
            return property != null && property.required();
        }

        /** Whether the property may be {@code null}. */
        public boolean isNullable() {
            return hasNullable(field.getAnnotations()) || hasNullable(field.getAnnotatedType().getAnnotations());
        }
    }

    private static String jsonName(Field field, PropertyNamingStrategies.NamingBase naming) {
        JsonProperty property = field.getAnnotation(JsonProperty.class);
        if (property != null && !property.value().isEmpty()) {
            return property.value();
        }
        return naming != null ? naming.translate(field.getName()) : field.getName();
    }

    private static boolean hasNullable(Annotation[] annotations) {
        for (Annotation annotation : annotations) {
            if (annotation.annotationType().getSimpleName().equals("Nullable")) {
                return true;
            }
        }
        return false;
    }

    // Pydantic's GenerateJsonSchema.sort: keys sorted at every level except directly under "properties" and
    // "default".
    private static ObjectNode sortObject(ObjectNode obj, String parentKey) {
        Map<String, JsonNode> entries = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = obj.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            entries.put(field.getKey(), field.getValue());
        }
        if (!"properties".equals(parentKey) && !"default".equals(parentKey)) {
            entries = new TreeMap<>(entries);
        }
        ObjectNode sorted = NODES.objectNode();
        for (Map.Entry<String, JsonNode> entry : entries.entrySet()) {
            sorted.set(entry.getKey(), sortNode(entry.getValue(), entry.getKey()));
        }
        return sorted;
    }

    private static JsonNode sortNode(JsonNode node, String parentKey) {
        if (node instanceof ObjectNode) {
            return sortObject((ObjectNode) node, parentKey);
        }
        if (node instanceof ArrayNode) {
            ArrayNode array = NODES.arrayNode();
            for (JsonNode item : node) {
                array.add(sortNode(item, parentKey));
            }
            return array;
        }
        return node == null ? null : node.deepCopy();
    }

    private static final class Generator {
        private final PropertyNamingStrategies.NamingBase naming;
        private final Set<Class<?>> inProgress = new HashSet<>();
        final Map<String, ObjectNode> defs = new LinkedHashMap<>();

        Generator(PropertyNamingStrategies.NamingBase naming) {
            this.naming = naming;
        }

        ObjectNode modelSchema(Class<?> type) {
            inProgress.add(type);
            ObjectNode schema = NODES.objectNode();
            JsonClassDescription typeDescription = type.getAnnotation(JsonClassDescription.class);
            if (typeDescription != null && !typeDescription.value().isEmpty()) {
                schema.put("description", typeDescription.value());
            }
            ObjectNode properties = NODES.objectNode();
            ArrayNode required = NODES.arrayNode();
            for (Property property : properties(type, naming)) {
                Field field = property.getField();
                boolean isNullable = property.isNullable();
                boolean isRequired = property.isRequired();
                ObjectNode propertySchema = typeSchema(field.getGenericType(), field.getAnnotatedType());

                // Pydantic gives no title to a field whose schema is a reference to a model or enum.
                boolean isReference = propertySchema.has("$ref");
                if (isNullable) {
                    propertySchema = anyOfNull(propertySchema);
                }
                JsonProperty jsonProperty = field.getAnnotation(JsonProperty.class);
                if (jsonProperty != null && !jsonProperty.defaultValue().isEmpty()) {
                    propertySchema.set("default", parseDefault(jsonProperty.defaultValue()));
                } else if (isNullable && !isRequired) {
                    propertySchema.putNull("default");
                }
                JsonPropertyDescription description = field.getAnnotation(JsonPropertyDescription.class);
                if (description != null && !description.value().isEmpty()) {
                    propertySchema.put("description", description.value());
                }
                if (!isReference) {
                    propertySchema.put("title", fieldTitle(property.getName()));
                }
                properties.set(property.getName(), propertySchema);
                if (isRequired) {
                    required.add(property.getName());
                }
            }
            schema.set("properties", properties);
            if (required.size() > 0) {
                schema.set("required", required);
            }
            schema.put("title", title(type));
            schema.put("type", "object");
            inProgress.remove(type);
            return schema;
        }

        private ObjectNode typeSchema(Type type, AnnotatedType annotated) {
            Class<?> raw = rawClass(type);
            if (raw == String.class || raw == char.class || raw == Character.class) {
                return simple("string");
            }
            if (raw == boolean.class || raw == Boolean.class) {
                return simple("boolean");
            }
            if (raw.isEnum()) {
                return reference(raw, () -> {
                    ObjectNode schema = NODES.objectNode();
                    ArrayNode names = schema.putArray("enum");
                    for (Object constant : raw.getEnumConstants()) {
                        names.add(enumName((Enum<?>) constant));
                    }
                    schema.put("title", title(raw));
                    schema.put("type", "string");
                    return schema;
                });
            }
            if (raw == int.class || raw == long.class || raw == short.class || raw == byte.class
                    || raw == Integer.class || raw == Long.class || raw == Short.class || raw == Byte.class
                    || raw == BigInteger.class) {
                return simple("integer");
            }
            if (raw == float.class || raw == double.class || raw == Float.class || raw == Double.class
                    || raw == BigDecimal.class) {
                return simple("number");
            }
            String format = null;
            if (raw == OffsetDateTime.class || raw == ZonedDateTime.class || raw == Instant.class
                    || raw == LocalDateTime.class) {
                format = "date-time";
            } else if (raw == LocalDate.class) {
                format = "date";
            } else if (raw == LocalTime.class || raw == OffsetTime.class) {
                format = "time";
            } else if (raw == Duration.class) {
                format = "duration";
            } else if (raw == UUID.class) {
                format = "uuid";
            }
            if (format != null) {
                ObjectNode schema = NODES.objectNode();
                schema.put("format", format);
                schema.put("type", "string");
                return schema;
            }
            if (raw == Object.class || JsonNode.class.isAssignableFrom(raw)) {
                return NODES.objectNode();
            }
            if (Map.class.isAssignableFrom(raw)) {
                ObjectNode schema = NODES.objectNode();
                schema.set("additionalProperties", elementSchema(typeArgument(type, 1), annotatedArgument(annotated, 1)));
                schema.put("type", "object");
                return schema;
            }
            if (raw.isArray() || Iterable.class.isAssignableFrom(raw)) {
                Type elementType;
                AnnotatedType elementAnnotated;
                if (type instanceof GenericArrayType) {
                    elementType = ((GenericArrayType) type).getGenericComponentType();
                    elementAnnotated = annotated instanceof AnnotatedArrayType
                            ? ((AnnotatedArrayType) annotated).getAnnotatedGenericComponentType() : null;
                } else if (raw.isArray()) {
                    elementType = raw.getComponentType();
                    elementAnnotated = annotated instanceof AnnotatedArrayType
                            ? ((AnnotatedArrayType) annotated).getAnnotatedGenericComponentType() : null;
                } else {
                    elementType = typeArgument(type, 0);
                    elementAnnotated = annotatedArgument(annotated, 0);
                }
                ObjectNode schema = NODES.objectNode();
                schema.set("items", elementSchema(elementType, elementAnnotated));
                schema.put("type", "array");
                return schema;
            }
            if (raw.isPrimitive()) {
                throw new UnsupportedOperationException("Cannot generate a JSON schema for " + raw + ".");
            }
            return reference(raw, () -> modelSchema(raw));
        }

        private ObjectNode elementSchema(Type type, AnnotatedType annotated) {
            ObjectNode schema = typeSchema(type, annotated);
            boolean nullable = annotated != null && hasNullable(annotated.getAnnotations());
            return nullable ? anyOfNull(schema) : schema;
        }

        private ObjectNode reference(Class<?> type, java.util.function.Supplier<ObjectNode> build) {
            String name = title(type);
            if (!defs.containsKey(name) && !inProgress.contains(type)) {
                // A type being built (a recursive reference) is only referenced; $defs is sorted at the end.
                ObjectNode built = build.get();
                defs.put(name, built);
            }
            ObjectNode ref = NODES.objectNode();
            ref.put("$ref", "#/$defs/" + name);
            return ref;
        }

        private static ObjectNode simple(String type) {
            ObjectNode schema = NODES.objectNode();
            schema.put("type", type);
            return schema;
        }
    }

    private static ObjectNode anyOfNull(ObjectNode schema) {
        ObjectNode wrapper = NODES.objectNode();
        ArrayNode anyOf = wrapper.putArray("anyOf");
        anyOf.add(schema);
        anyOf.addObject().put("type", "null");
        return wrapper;
    }

    private static JsonNode parseDefault(String text) {
        try {
            return DEFAULT_PARSER.readTree(text);
        } catch (JsonProcessingException e) {
            return NODES.textNode(text);
        }
    }

    /** The JSON name of an enum constant: its {@link JsonProperty#value()}, or its name. */
    static String enumName(Enum<?> constant) {
        try {
            JsonProperty property = constant.getDeclaringClass().getField(constant.name())
                    .getAnnotation(JsonProperty.class);
            if (property != null && !property.value().isEmpty()) {
                return property.value();
            }
        } catch (NoSuchFieldException e) {
            // Fall through to the constant's name.
        }
        return constant.name();
    }

    private static Class<?> rawClass(Type type) {
        if (type instanceof Class) {
            return (Class<?>) type;
        }
        if (type instanceof ParameterizedType) {
            return rawClass(((ParameterizedType) type).getRawType());
        }
        if (type instanceof GenericArrayType) {
            return java.lang.reflect.Array.newInstance(
                    rawClass(((GenericArrayType) type).getGenericComponentType()), 0).getClass();
        }
        if (type instanceof WildcardType) {
            Type[] upper = ((WildcardType) type).getUpperBounds();
            return upper.length > 0 ? rawClass(upper[0]) : Object.class;
        }
        return Object.class;
    }

    private static Type typeArgument(Type type, int index) {
        if (type instanceof ParameterizedType) {
            Type[] args = ((ParameterizedType) type).getActualTypeArguments();
            if (index < args.length) {
                return args[index];
            }
        }
        return Object.class;
    }

    private static AnnotatedType annotatedArgument(AnnotatedType annotated, int index) {
        if (annotated instanceof AnnotatedParameterizedType) {
            AnnotatedType[] args = ((AnnotatedParameterizedType) annotated).getAnnotatedActualTypeArguments();
            if (index < args.length) {
                return args[index];
            }
        }
        return null;
    }

    private static void validateModel(JsonNode value, Class<?> type, PropertyNamingStrategies.NamingBase naming,
            String path, Set<Class<?>> seen) {
        if (value == null || !value.isObject()) {
            throw new IllegalArgumentException(path + ": expected an object");
        }
        for (Property property : properties(type, naming)) {
            String propertyPath = path + "." + property.getName();
            JsonNode child = value.get(property.getName());
            if (child == null) {
                if (property.isRequired()) {
                    throw new IllegalArgumentException(propertyPath + ": field required");
                }
                continue;
            }
            if (child.isNull()) {
                if (!property.isNullable()) {
                    throw new IllegalArgumentException(propertyPath + ": must not be null");
                }
                continue;
            }
            validateValue(child, property.getField().getGenericType(), property.getField().getAnnotatedType(), naming,
                    propertyPath, seen);
        }
    }

    private static void validateValue(JsonNode value, Type type, AnnotatedType annotated,
            PropertyNamingStrategies.NamingBase naming, String path, Set<Class<?>> seen) {
        Class<?> raw = rawClass(type);
        if (Map.class.isAssignableFrom(raw)) {
            if (!value.isObject()) {
                throw new IllegalArgumentException(path + ": expected an object");
            }
            Type valueType = typeArgument(type, 1);
            AnnotatedType valueAnnotated = annotatedArgument(annotated, 1);
            Iterator<Map.Entry<String, JsonNode>> fields = value.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                validateElement(field.getValue(), valueType, valueAnnotated, naming, path + "." + field.getKey(), seen);
            }
            return;
        }
        if ((raw.isArray() && raw != byte[].class) || Iterable.class.isAssignableFrom(raw)) {
            if (!value.isArray()) {
                throw new IllegalArgumentException(path + ": expected an array");
            }
            Type elementType = raw.isArray() ? raw.getComponentType() : typeArgument(type, 0);
            AnnotatedType elementAnnotated = raw.isArray()
                    ? (annotated instanceof AnnotatedArrayType
                            ? ((AnnotatedArrayType) annotated).getAnnotatedGenericComponentType() : null)
                    : annotatedArgument(annotated, 0);
            int i = 0;
            for (JsonNode item : value) {
                validateElement(item, elementType, elementAnnotated, naming, path + "[" + i++ + "]", seen);
            }
            return;
        }
        if (isModelClass(raw) && seen.add(raw)) {
            try {
                validateModel(value, raw, naming, path, seen);
            } finally {
                seen.remove(raw);
            }
        }
    }

    private static void validateElement(JsonNode value, Type type, AnnotatedType annotated,
            PropertyNamingStrategies.NamingBase naming, String path, Set<Class<?>> seen) {
        if (value.isNull()) {
            if (annotated == null || !hasNullable(annotated.getAnnotations())) {
                if (rawClass(type) != Object.class) {
                    throw new IllegalArgumentException(path + ": must not be null");
                }
            }
            return;
        }
        validateValue(value, type, annotated, naming, path, seen);
    }

    private static boolean isModelClass(Class<?> raw) {
        return !raw.isPrimitive() && !raw.isEnum() && !raw.isArray() && raw != Object.class
                && !raw.getName().startsWith("java.") && !JsonNode.class.isAssignableFrom(raw);
    }
}
