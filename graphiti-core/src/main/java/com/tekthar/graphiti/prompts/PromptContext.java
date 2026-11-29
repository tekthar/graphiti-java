// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Prompts/PromptContext.cs (a graphiti-net addition).

package com.tekthar.graphiti.prompts;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;

/** Reads prompt context values the way upstream's f-strings do. */
final class PromptContext {
    private PromptContext() {
    }

    /**
     * {@code context['key']}: the value, which must be present (it may be {@code null}).
     *
     * @throws NoSuchElementException the context has no such key (Python's {@code KeyError})
     */
    static Object get(Map<String, Object> context, String key) {
        Objects.requireNonNull(context, "context");
        if (!context.containsKey(key)) {
            throw new NoSuchElementException("The prompt context has no '" + key + "' value.");
        }
        return context.get(key);
    }

    /** {@code context.get('key')}. */
    static Object getOrDefault(Map<String, Object> context, String key) {
        return getOrDefault(context, key, null);
    }

    /** {@code context.get('key', default)}. */
    static Object getOrDefault(Map<String, Object> context, String key, Object defaultValue) {
        Objects.requireNonNull(context, "context");
        return context.containsKey(key) ? context.get(key) : defaultValue;
    }

    /** {@code {context['key']}} in an f-string. */
    static String str(Map<String, Object> context, String key) {
        return PythonText.str(get(context, key));
    }

    /** {@code {to_prompt_json(context['key'])}} in an f-string. */
    static String json(Map<String, Object> context, String key) {
        return PromptHelpers.toPromptJson(get(context, key));
    }
}
