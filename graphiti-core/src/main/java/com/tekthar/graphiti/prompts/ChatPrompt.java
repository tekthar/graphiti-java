// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/models.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** The system and user text of a prompt, as every prompt builder returns it. Immutable. */
public final class ChatPrompt {
    private final String system;
    private final String user;

    /**
     * Creates a prompt.
     *
     * @param system the system message's text, without the {@link PromptHelpers#DO_NOT_ESCAPE_UNICODE} note
     * @param user the user message's text
     */
    public ChatPrompt(String system, String user) {
        this.system = Objects.requireNonNull(system, "system");
        this.user = Objects.requireNonNull(user, "user");
    }

    /** The system message's text, without the {@link PromptHelpers#DO_NOT_ESCAPE_UNICODE} note. */
    public String getSystem() {
        return system;
    }

    /** The user message's text. */
    public String getUser() {
        return user;
    }

    /** A copy with different system text. */
    public ChatPrompt withSystem(String value) {
        return new ChatPrompt(value, user);
    }

    /** A copy with different user text. */
    public ChatPrompt withUser(String value) {
        return new ChatPrompt(system, value);
    }

    /**
     * Builds a prompt from exactly one system message followed by one user message.
     *
     * @throws IllegalArgumentException the messages are not a system message followed by a user message
     */
    public static ChatPrompt fromMessages(List<Message> messages) {
        Objects.requireNonNull(messages, "messages");
        if (messages.size() != 2) {
            throw new IllegalArgumentException("ChatPrompt requires exactly two messages");
        }
        if (!"system".equals(messages.get(0).getRole()) || !"user".equals(messages.get(1).getRole())) {
            throw new IllegalArgumentException("ChatPrompt requires a system message followed by a user message");
        }
        return new ChatPrompt(messages.get(0).getContent(), messages.get(1).getContent());
    }

    /** {@link #asMessages(boolean)} with the unicode note appended. */
    public List<Message> asMessages() {
        return asMessages(true);
    }

    /**
     * Renders the prompt as the messages sent to the LLM. By default the system message ends with
     * {@link PromptHelpers#DO_NOT_ESCAPE_UNICODE} so providers keep non-ASCII characters as they are.
     *
     * @param appendUnicodeNote append the note to the system message
     * @return new, mutable messages in a mutable list, which the LLM client may change
     */
    public List<Message> asMessages(boolean appendUnicodeNote) {
        List<Message> messages = new ArrayList<>(2);
        messages.add(new Message("system", appendUnicodeNote ? system + PromptHelpers.DO_NOT_ESCAPE_UNICODE : system));
        messages.add(new Message("user", user));
        return messages;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ChatPrompt && ((ChatPrompt) o).system.equals(system) && ((ChatPrompt) o).user.equals(user);
    }

    @Override
    public int hashCode() {
        return system.hashCode() * 31 + user.hashCode();
    }

    @Override
    public String toString() {
        return "ChatPrompt{system=" + system + ", user=" + user + "}";
    }
}
