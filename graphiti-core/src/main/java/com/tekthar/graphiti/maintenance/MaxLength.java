// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: graphiti-net reads System.ComponentModel.DataAnnotations' [MaxLength] / [StringLength].

package com.tekthar.graphiti.maintenance;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * An explicit length cap on a string (or list-of-strings) attribute of a custom entity or edge type, as Pydantic's
 * {@code Field(max_length=n)}. {@link AttributeUtils#capStringAttributes} uses it instead of the default cap. A value of
 * 0 or less is ignored. It is not written into the JSON schema, as in graphiti-net.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface MaxLength {
    /** The cap, in code points. */
    int value();
}
