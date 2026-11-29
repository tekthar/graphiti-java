// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition: Java has no nullable reference annotations, which graphiti-net's response schemas use.

package com.tekthar.graphiti.prompts;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a response-model field (or a type argument, such as {@code List<@Nullable String>}) that may be
 * {@code null}. {@link ResponseSchema} writes it as {@code {"anyOf": [schema, {"type": "null"}]}}, as Pydantic writes
 * {@code X | None}, and reading a response accepts {@code null} for it. Any runtime annotation named
 * {@code Nullable} (JSR-305, JSpecify and others) works the same.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.TYPE_USE})
public @interface Nullable {
}
