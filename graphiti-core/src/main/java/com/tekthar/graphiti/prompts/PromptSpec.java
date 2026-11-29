// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/models.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import java.util.Objects;

/** The fixed response schema of a prompt. Only prompt text can be overridden; schemas cannot. */
public final class PromptSpec {
    private final String name;
    private final Class<?> responseModel;
    private final boolean dynamicSchema;

    /**
     * Creates a spec.
     *
     * @param name the prompt name, such as {@code extract_nodes.extract_message}
     * @param responseModel the type the response is parsed into, or {@code null} when the prompt has no fixed schema
     * @param dynamicSchema the caller supplies the schema for each call (attribute extraction for custom entity and
     *     edge types)
     */
    public PromptSpec(String name, Class<?> responseModel, boolean dynamicSchema) {
        this.name = Objects.requireNonNull(name, "name");
        this.responseModel = responseModel;
        this.dynamicSchema = dynamicSchema;
    }

    /** The prompt name. */
    public String getName() {
        return name;
    }

    /** The response type, or {@code null}. */
    public Class<?> getResponseModel() {
        return responseModel;
    }

    /** Whether the caller supplies the schema for each call. */
    public boolean isDynamicSchema() {
        return dynamicSchema;
    }

    @Override
    public String toString() {
        return "PromptSpec{name=" + name + ", responseModel="
                + (responseModel == null ? null : responseModel.getSimpleName()) + ", dynamicSchema=" + dynamicSchema
                + "}";
    }
}
