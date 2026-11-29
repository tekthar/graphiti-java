// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/errors.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti;

/** A custom entity type uses a protected attribute name. */
public final class EntityTypeValidationException extends GraphitiException {
    private final String entityType;
    private final String entityTypeAttribute;

    public EntityTypeValidationException(String entityType, String entityTypeAttribute) {
        super(entityTypeAttribute + " cannot be used as an attribute for " + entityType
                + " as it is a protected attribute name.");
        this.entityType = entityType;
        this.entityTypeAttribute = entityTypeAttribute;
    }

    /** The custom entity type. */
    public String getEntityType() {
        return entityType;
    }

    /** The protected attribute name it uses. */
    public String getEntityTypeAttribute() {
        return entityTypeAttribute;
    }
}
