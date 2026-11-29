// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/models.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import java.util.Objects;

/**
 * A message sent to the LLM. The content is mutable because the LLM client appends to it, as upstream does.
 */
public final class Message {
    private final String role;
    private String content;

    public Message(String role, String content) {
        this.role = Objects.requireNonNull(role, "role");
        this.content = Objects.requireNonNull(content, "content");
    }

    /** {@code system}, {@code user} or {@code assistant}. */
    public String getRole() {
        return role;
    }

    /** The text. */
    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = Objects.requireNonNull(content, "content");
    }

    @Override
    public String toString() {
        return "Message{role=" + role + ", content=" + content + "}";
    }
}
