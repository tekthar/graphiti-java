// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Llm/ResponseModelSchema.cs (a graphiti-net addition).

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.prompts.ResponseSchema;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Turns a response model type (a class whose JSON property names are snake_case) into a JSON schema, and reads LLM
 * output back into it. Upstream uses Pydantic's {@code model_json_schema()} for this; every LLM client gets its
 * schemas from here, and the schemas come from {@link ResponseSchema}, so providers see the schema upstream sends.
 *
 * <p>Response models are plain classes: fields name the properties (snake_case by default, or
 * {@code @JsonProperty("name")}), and a no-argument constructor (it may be private) lets them be read. See
 * {@link ResponseSchema} for the annotations the schema honours. Reading uses fields only, never getters or setters.
 */
public final class ResponseModelSchema {
    /** The naming strategy for fields without an explicit name: snake_case, as Pydantic models are. */
    public static final PropertyNamingStrategies.NamingBase NAMING =
            (PropertyNamingStrategies.NamingBase) PropertyNamingStrategies.SNAKE_CASE;

    private static final int MAX_REF_DEPTH = 32;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE)
            .setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
            .setVisibility(PropertyAccessor.CREATOR, JsonAutoDetect.Visibility.ANY)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    private ResponseModelSchema() {
    }

    /** The mapper used to read responses into response models: snake_case names, fields only. */
    public static ObjectMapper getMapper() {
        return MAPPER;
    }

    /** The schema name sent to providers; upstream uses the Pydantic class name. */
    public static String getName(Class<?> responseModel) {
        return ResponseSchema.title(Objects.requireNonNull(responseModel, "responseModel"));
    }

    /** The JSON schema of {@code responseModel}, with references inlined. */
    public static ObjectNode getSchema(Class<?> responseModel) {
        ObjectNode generated = ResponseSchema.generate(Objects.requireNonNull(responseModel, "responseModel"), NAMING);
        ObjectNode schema = generated.deepCopy();
        inlineRefs(schema, generated, 0);
        schema.remove("$defs");
        return schema;
    }

    /** The schema as upstream writes it into prompts: {@code json.dumps(model_json_schema())}. */
    public static String serialize(Class<?> responseModel) {
        return ResponseSchema.toPromptJson(responseModel, NAMING);
    }

    /**
     * Makes a schema meet OpenAI's strict structured-output subset, as the OpenAI Python SDK's
     * {@code to_strict_json_schema} does for {@code responses.parse}: every object gets
     * {@code additionalProperties: false} and lists all its properties as required, and defaults are dropped.
     */
    public static ObjectNode toStrictSchema(ObjectNode schema) {
        ObjectNode strict = Objects.requireNonNull(schema, "schema").deepCopy();
        makeStrict(strict);
        return strict;
    }

    /**
     * Reads a response into a response model, checking first that required fields are present and that no
     * non-nullable field is {@code null}, as Pydantic validation would.
     *
     * @throws JsonResponseException the response does not match the model
     */
    public static <T> T readValue(JsonNode response, Class<T> responseModel) {
        Objects.requireNonNull(responseModel, "responseModel");
        if (response == null || response.isNull() || response.isMissingNode()) {
            throw new JsonResponseException("The LLM returned null for " + responseModel.getSimpleName() + ".");
        }
        try {
            ResponseSchema.validate(response, responseModel, NAMING);
            return MAPPER.treeToValue(response, responseModel);
        } catch (IllegalArgumentException | JsonProcessingException e) {
            throw new JsonResponseException(
                    "The response does not match " + responseModel.getSimpleName() + ": " + e.getMessage(), e);
        }
    }

    private static void inlineRefs(JsonNode node, ObjectNode original, int depth) {
        if (node instanceof ObjectNode) {
            ObjectNode obj = (ObjectNode) node;
            List<String> keys = new ArrayList<>();
            obj.fieldNames().forEachRemaining(keys::add);
            for (String key : keys) {
                JsonNode child = obj.get(key);
                ObjectNode resolved = child instanceof ObjectNode
                        ? resolveRef((ObjectNode) child, original, depth) : null;
                if (resolved != null) {
                    obj.set(key, resolved);
                    inlineRefs(resolved, original, depth + 1);
                } else {
                    inlineRefs(child, original, depth);
                }
            }
        } else if (node instanceof ArrayNode) {
            ArrayNode arr = (ArrayNode) node;
            for (int i = 0; i < arr.size(); i++) {
                JsonNode child = arr.get(i);
                ObjectNode resolved = child instanceof ObjectNode
                        ? resolveRef((ObjectNode) child, original, depth) : null;
                if (resolved != null) {
                    arr.set(i, resolved);
                    inlineRefs(resolved, original, depth + 1);
                } else {
                    inlineRefs(child, original, depth);
                }
            }
        }
    }

    private static ObjectNode resolveRef(ObjectNode obj, ObjectNode original, int depth) {
        JsonNode ref = obj.get("$ref");
        if (depth >= MAX_REF_DEPTH || ref == null || !ref.isTextual() || !ref.textValue().startsWith("#")) {
            return null;
        }
        JsonNode target = original;
        for (String raw : ref.textValue().substring(1).split("/")) {
            if (raw.isEmpty()) {
                continue;
            }
            String segment = raw.replace("~1", "/").replace("~0", "~");
            if (target instanceof ObjectNode) {
                target = target.get(segment);
            } else if (target instanceof ArrayNode) {
                try {
                    target = target.get(Integer.parseInt(segment));
                } catch (NumberFormatException e) {
                    target = null;
                }
            } else {
                target = null;
            }
        }
        if (!(target instanceof ObjectNode)) {
            return null;
        }
        ObjectNode resolved = ((ObjectNode) target).deepCopy();
        // Keep sibling keywords such as "description" next to the reference.
        Iterator<Map.Entry<String, JsonNode>> fields = obj.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            if (!field.getKey().equals("$ref")) {
                resolved.set(field.getKey(), field.getValue() == null ? null : field.getValue().deepCopy());
            }
        }
        return resolved;
    }

    private static void makeStrict(JsonNode node) {
        if (node instanceof ObjectNode) {
            ObjectNode obj = (ObjectNode) node;
            obj.remove("default");
            JsonNode properties = obj.get("properties");
            if (properties instanceof ObjectNode) {
                obj.put("additionalProperties", false);
                ArrayNode required = obj.putArray("required");
                properties.fieldNames().forEachRemaining(required::add);
                for (JsonNode value : properties) {
                    makeStrict(value);
                }
            } else if (isObjectType(obj) && !obj.has("additionalProperties")) {
                obj.put("additionalProperties", false);
            }
            Iterator<Map.Entry<String, JsonNode>> fields = obj.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (!field.getKey().equals("properties")) {
                    makeStrict(field.getValue());
                }
            }
        } else if (node instanceof ArrayNode) {
            for (JsonNode item : node) {
                makeStrict(item);
            }
        }
    }

    private static boolean isObjectType(ObjectNode obj) {
        JsonNode type = obj.get("type");
        if (type == null) {
            return false;
        }
        if (type.isTextual()) {
            return "object".equals(type.textValue());
        }
        if (type.isArray()) {
            for (JsonNode t : type) {
                if (t.isTextual() && "object".equals(t.textValue())) {
                    return true;
                }
            }
        }
        return false;
    }
}
