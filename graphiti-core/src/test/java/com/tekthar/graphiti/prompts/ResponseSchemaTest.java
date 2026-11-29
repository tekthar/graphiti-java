// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Prompts/ResponseSchemaTests.cs.

package com.tekthar.graphiti.prompts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.annotation.JsonClassDescription;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.tekthar.graphiti.llm.JsonResponseException;
import com.tekthar.graphiti.llm.ResponseModelSchema;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ResponseSchemaTest {
    private static final Map<String, Class<?>> MODEL_TYPES = modelTypes();

    private static Map<String, Class<?>> modelTypes() {
        Map<String, Class<?>> m = new LinkedHashMap<>();
        m.put("ExtractedEntity", ExtractedEntity.class);
        m.put("ExtractedEntities", ExtractedEntities.class);
        m.put("EntitySummary", EntitySummary.class);
        m.put("SummarizedEntity", SummarizedEntity.class);
        m.put("SummarizedEntities", SummarizedEntities.class);
        m.put("NodeDuplicate", NodeDuplicate.class);
        m.put("NodeResolutions", NodeResolutions.class);
        m.put("Edge", ExtractedEdge.class);
        m.put("ExtractedEdges", ExtractedEdges.class);
        m.put("EdgeTimestamps", EdgeTimestamps.class);
        m.put("BatchEdgeTimestamps", BatchEdgeTimestamps.class);
        m.put("CombinedEntity", CombinedEntity.class);
        m.put("CombinedFact", CombinedFact.class);
        m.put("CombinedExtraction", CombinedExtraction.class);
        m.put("EdgeDuplicate", EdgeDuplicate.class);
        m.put("Summary", Summary.class);
        m.put("SummaryDescription", SummaryDescription.class);
        m.put("SagaSummary", SagaSummary.class);
        m.put("QueryExpansion", QueryExpansion.class);
        m.put("QAResponse", QAResponse.class);
        m.put("EvalResponse", EvalResponse.class);
        m.put("EvalAddEpisodeResults", EvalAddEpisodeResults.class);
        return m;
    }

    static Stream<String> upstreamModels() {
        return PromptFixtures.responseSchemas().keySet().stream();
    }

    @ParameterizedTest
    @MethodSource("upstreamModels")
    void schemaMatchesPydanticModelJsonSchema(String upstreamName) {
        String expected = PromptFixtures.responseSchemas().get(upstreamName);
        Class<?> type = MODEL_TYPES.get(upstreamName);
        assertNotNull(type, "No Java type for " + upstreamName);

        assertEquals(expected, ResponseSchema.toPromptJson(type));
    }

    @Test
    void everyBuiltinResponseModelHasAnUpstreamSchema() {
        for (PromptSpec spec : PromptLibrary.BUILTIN_SPECS.values()) {
            if (spec.getResponseModel() != null) {
                assertTrue(MODEL_TYPES.containsValue(spec.getResponseModel()), spec.getName());
            }
        }
    }

    @Test
    void responseModelsRoundTripUpstreamJson() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String json = "{\"extracted_entities\": [{\"name\": \"Alice\", \"entity_type_id\": 1}, "
                + "{\"name\": \"Bob\", \"entity_type_id\": 0, \"episode_indices\": [0, 2]}]}";

        ExtractedEntities parsed = ResponseModelSchema.readValue(mapper.readTree(json), ExtractedEntities.class);

        assertEquals("Alice", parsed.getEntities().get(0).getName());
        assertEquals(List.of(0), parsed.getEntities().get(0).getEpisodeIndices());
        assertEquals(List.of(0, 2), parsed.getEntities().get(1).getEpisodeIndices());
        assertThrows(JsonResponseException.class,
                () -> ResponseModelSchema.readValue(mapper.readTree("{}"), ExtractedEntities.class));
    }

    @Test
    void fieldTitlesFollowPythonTitleCase() {
        assertEquals("Entity Type Id", ResponseSchema.fieldTitle("entity_type_id"));
        assertEquals("Answer", ResponseSchema.fieldTitle("ANSWER"));
        assertEquals("Abc1Def", ResponseSchema.fieldTitle("abc1def"));
        assertEquals("Firstname", ResponseSchema.fieldTitle("firstName"));
    }

    enum Plan {
        Free,
        Pro,
    }

    @JsonClassDescription("A customer.")
    static final class Customer {
        @JsonProperty(required = true)
        @JsonPropertyDescription("Full name")
        String name;

        @Nullable
        String email;

        @Nullable
        Integer age;

        Plan plan;

        @JsonPropertyDescription("the plan")
        Plan plan2;

        @JsonProperty(defaultValue = "3")
        int seats = 3;

        List<Address> addresses = List.of();

        @Nullable
        Address billing;

        @JsonPropertyDescription("ship")
        Address shipping;

        Map<String, Double> scores = Map.of();

        @Nullable
        OffsetDateTime since;

        @JsonIgnore
        String hidden = "";

        @Nullable
        Object extra;
    }

    static final class Address {
        @JsonProperty(value = "street_name", required = true)
        String street;

        @Nullable
        String city;
    }

    @Test
    void customTypesMapLikePydantic() {
        String json = ResponseSchema.toPromptJson(Customer.class, (PropertyNamingStrategies.NamingBase)
                PropertyNamingStrategies.SNAKE_CASE);

        assertEquals("{\"$defs\": {\"Address\": {\"properties\": {\"street_name\": {\"title\": \"Street Name\", "
                + "\"type\": \"string\"}, \"city\": {\"anyOf\": [{\"type\": \"string\"}, {\"type\": \"null\"}], "
                + "\"default\": null, \"title\": \"City\"}}, \"required\": [\"street_name\"], \"title\": \"Address\", "
                + "\"type\": \"object\"}, \"Plan\": {\"enum\": [\"Free\", \"Pro\"], \"title\": \"Plan\", \"type\": "
                + "\"string\"}}, \"description\": \"A customer.\", \"properties\": {\"name\": {\"description\": "
                + "\"Full name\", \"title\": \"Name\", \"type\": \"string\"}, \"email\": {\"anyOf\": [{\"type\": "
                + "\"string\"}, {\"type\": \"null\"}], \"default\": null, \"title\": \"Email\"}, \"age\": {\"anyOf\": "
                + "[{\"type\": \"integer\"}, {\"type\": \"null\"}], \"default\": null, \"title\": \"Age\"}, \"plan\": "
                + "{\"$ref\": \"#/$defs/Plan\"}, \"plan2\": {\"$ref\": \"#/$defs/Plan\", \"description\": \"the plan\"}, "
                + "\"seats\": {\"default\": 3, \"title\": \"Seats\", \"type\": \"integer\"}, \"addresses\": {\"items\": "
                + "{\"$ref\": \"#/$defs/Address\"}, \"title\": \"Addresses\", \"type\": \"array\"}, \"billing\": "
                + "{\"anyOf\": [{\"$ref\": \"#/$defs/Address\"}, {\"type\": \"null\"}], \"default\": null}, "
                + "\"shipping\": {\"$ref\": \"#/$defs/Address\", \"description\": \"ship\"}, \"scores\": "
                + "{\"additionalProperties\": {\"type\": \"number\"}, \"title\": \"Scores\", \"type\": \"object\"}, "
                + "\"since\": {\"anyOf\": [{\"format\": \"date-time\", \"type\": \"string\"}, {\"type\": \"null\"}], "
                + "\"default\": null, \"title\": \"Since\"}, \"extra\": {\"anyOf\": [{}, {\"type\": \"null\"}], "
                + "\"default\": null, \"title\": \"Extra\"}}, \"required\": [\"name\"], \"title\": \"Customer\", "
                + "\"type\": \"object\"}", json);
    }
}
