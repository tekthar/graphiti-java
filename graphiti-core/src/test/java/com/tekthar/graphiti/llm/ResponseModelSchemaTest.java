// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Llm/ResponseModelSchemaTests.cs.

package com.tekthar.graphiti.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tekthar.graphiti.prompts.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ResponseModelSchemaTest {
    static final class SchemaEntity {
        @JsonProperty(required = true)
        @JsonPropertyDescription("Name of the entity")
        String name;

        @JsonProperty(required = true)
        int entityTypeId;

        @Nullable
        String summary;
    }

    @JsonClassDescription("Extracted entities.")
    static final class SchemaEntities {
        @JsonProperty(required = true)
        List<SchemaEntity> extractedEntities;

        @Nullable
        SchemaEntity primary;
    }

    private static List<String> keys(JsonNode node) {
        List<String> keys = new ArrayList<>();
        node.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(v -> values.add(v.textValue()));
        return values;
    }

    @Test
    void schemaUsesSnakeCaseTitlesAndDescriptions() {
        ObjectNode schema = ResponseModelSchema.getSchema(SchemaEntity.class);

        assertEquals("SchemaEntity", schema.get("title").textValue());
        JsonNode properties = schema.get("properties");
        assertEquals(List.of("name", "entity_type_id", "summary"), keys(properties));
        assertEquals("Name of the entity", properties.get("name").get("description").textValue());
        assertEquals("Entity Type Id", properties.get("entity_type_id").get("title").textValue());
        List<String> required = texts(schema.get("required"));
        assertTrue(required.contains("name"));
        assertTrue(required.contains("entity_type_id"));
        assertFalse(required.contains("summary"));
    }

    @Test
    void schemaInlinesRepeatedTypes() {
        ObjectNode schema = ResponseModelSchema.getSchema(SchemaEntities.class);

        assertFalse(schema.toString().contains("$ref"));
        assertEquals("Extracted entities.", schema.get("description").textValue());
        // Pydantic writes an optional nested model as anyOf [model, null].
        JsonNode primary = schema.get("properties").get("primary").get("anyOf").get(0);
        assertNotNull(primary.get("properties").get("entity_type_id"));
        assertNull(schema.get("$defs"));
    }

    @Test
    void strictSchemaRequiresEverythingAndForbidsExtraProperties() {
        ObjectNode strict = ResponseModelSchema.toStrictSchema(ResponseModelSchema.getSchema(SchemaEntities.class));

        assertStrict(strict);
        JsonNode item = strict.get("properties").get("extracted_entities").get("items");
        assertEquals(List.of("name", "entity_type_id", "summary"), texts(item.get("required")));
        assertFalse(strict.toString().contains("\"default\""));
    }

    @Test
    void serializeWritesPythonJsonDumpsFormat() {
        String text = ResponseModelSchema.serialize(SchemaEntity.class);

        assertTrue(text.startsWith("{\""));
        assertTrue(text.contains("\"name\": {"));
        assertTrue(text.contains("\", \""));
    }

    @Test
    void pythonJsonEscapesLikeJsonDumps() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("b", "caf\u00e9 \"q\"\n");
        node.putArray("a").add(1).add(true).addNull();

        assertEquals("{\"b\": \"caf\\u00e9 \\\"q\\\"\\n\", \"a\": [1, true, null]}", PythonJson.dumps(node));
        assertEquals("{\"a\": [1, true, null], \"b\": \"caf\\u00e9 \\\"q\\\"\\n\"}", PythonJson.dumps(node, true));
    }

    @Test
    void readValueAcceptsNullForNullableFieldsOnly() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        SchemaEntity entity = ResponseModelSchema.readValue(
                mapper.readTree("{\"name\": \"A\", \"entity_type_id\": 2, \"summary\": null, \"extra\": 1}"),
                SchemaEntity.class);
        assertEquals("A", entity.name);
        assertEquals(2, entity.entityTypeId);
        assertNull(entity.summary);

        org.junit.jupiter.api.Assertions.assertThrows(JsonResponseException.class, () -> ResponseModelSchema.readValue(
                mapper.readTree("{\"name\": null, \"entity_type_id\": 2}"), SchemaEntity.class));
        org.junit.jupiter.api.Assertions.assertThrows(JsonResponseException.class, () -> ResponseModelSchema.readValue(
                mapper.readTree("{\"extracted_entities\": [{\"name\": \"x\"}]}"), SchemaEntities.class));
    }

    private static void assertStrict(JsonNode node) {
        if (node.isObject()) {
            JsonNode properties = node.get("properties");
            if (properties != null && properties.isObject()) {
                assertFalse(node.get("additionalProperties").booleanValue());
                assertEquals(keys(properties), texts(node.get("required")));
                for (JsonNode value : properties) {
                    assertStrict(value);
                }
            }
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (!field.getKey().equals("properties")) {
                    assertStrict(field.getValue());
                }
            }
        } else if (node.isArray()) {
            for (JsonNode item : node) {
                assertStrict(item);
            }
        }
    }
}
