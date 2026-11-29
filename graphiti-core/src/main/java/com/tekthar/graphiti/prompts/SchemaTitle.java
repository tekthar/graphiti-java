// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition, standing in for the DisplayNameAttribute graphiti-net's response schemas use.

package com.tekthar.graphiti.prompts;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The title {@link ResponseSchema} gives a response model or enum, and the schema name sent to providers, instead
 * of the simple class name; upstream uses the Pydantic class name, which can differ from the Java one.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface SchemaTitle {
    /** The title. */
    String value();
}
