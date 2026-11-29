// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's tests/Prompts/PromptGoldenTests.cs.

package com.tekthar.graphiti.prompts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every prompt, rendered from several contexts, must match upstream's text byte for byte. The expected text comes from
 * {@code prompts/prompt_renders.json}, generated from the upstream sources with real Python formatting.
 */
class PromptGoldenTest {
    static List<Arguments> cases() {
        List<Arguments> data = new ArrayList<>();
        for (String context : PromptFixtures.contextNames()) {
            for (String name : PromptNames.ALL) {
                data.add(Arguments.of(context, name));
            }
        }
        return data;
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("cases")
    void promptMatchesUpstreamText(String contextName, String promptName) {
        String[] expected = PromptFixtures.render(contextName, promptName);

        ChatPrompt prompt = PromptLibrary.DEFAULT.build(promptName, PromptFixtures.context(contextName));

        assertEquals(expected[0], prompt.getSystem());
        assertEquals(expected[1], prompt.getUser());
    }

    @Test
    void fixturesCoverEveryPromptName() {
        for (String context : PromptFixtures.contextNames()) {
            for (String name : PromptNames.ALL) {
                PromptFixtures.render(context, name);
            }
        }
    }

    @Test
    void promptTextHasNoCarriageReturns() {
        Map<String, Object> context = PromptFixtures.context("minimal");
        for (String name : PromptNames.ALL) {
            ChatPrompt prompt = PromptLibrary.DEFAULT.build(name, context);
            assertFalse(prompt.getSystem().contains("\r"));
            assertFalse(prompt.getUser().contains("\r"));
        }
    }
}
