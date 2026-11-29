// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from tests/prompts/test_configurable_prompt_library.py, test_prompt_names.py, test_prompt_exports.py,
// test_legacy_prompt_compatibility.py and test_complete_prompt.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PromptLibraryTest {
    private static Map<String, Object> defaultExtractContext() {
        Map<String, Object> context = new HashMap<>();
        context.put("episode_content", "hi");
        context.put("previous_episodes", new ArrayList<>());
        context.put("custom_extraction_instructions", "");
        context.put("entity_types", new ArrayList<>());
        context.put("source_description", "test");
        return context;
    }

    private static ChatPrompt customExtractMessage(Map<String, Object> context) {
        return new ChatPrompt("custom system", "custom user");
    }

    private static Map<String, ChatPromptBuilder> overrides(String name, ChatPromptBuilder builder) {
        Map<String, ChatPromptBuilder> map = new HashMap<>();
        map.put(name, builder);
        return map;
    }

    @Test
    void createWithoutOverridesIsEquivalentToTheDefault() {
        PromptLibrary library = PromptLibrary.create();
        Map<String, Object> context = defaultExtractContext();

        ChatPrompt expected = PromptLibrary.DEFAULT.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, context);
        ChatPrompt actual = library.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, context);

        assertEquals(expected, actual);
        assertEquals(expected, ExtractNodesPrompts.extractMessage(context));
    }

    @Test
    void createAppliesASingleOverride() {
        PromptLibrary library = PromptLibrary.create(
                overrides(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, PromptLibraryTest::customExtractMessage));

        ChatPrompt prompt = library.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, new HashMap<>());

        assertEquals("custom system", prompt.getSystem());
        assertEquals("custom user", prompt.getUser());
        assertTrue(library.isOverridden(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE));
        assertEquals(Set.of(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE), library.getOverriddenPrompts());
    }

    @Test
    void createPreservesUnspecifiedDefaults() {
        PromptLibrary library = PromptLibrary.create(
                overrides(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, PromptLibraryTest::customExtractMessage));
        Map<String, Object> context = defaultExtractContext();

        assertEquals(ExtractNodesPrompts.extractText(context),
                library.build(PromptNames.EXTRACT_NODES_EXTRACT_TEXT, context));
        assertFalse(library.isOverridden(PromptNames.EXTRACT_EDGES_EDGE));
    }

    @Test
    void withOverridesLayersOnAnExistingLibrary() {
        PromptLibrary library = PromptLibrary.create(
                overrides(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, PromptLibraryTest::customExtractMessage))
                .withOverrides(overrides(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA,
                        context -> new ChatPrompt("CUSTOM_SAGA_PROMPT", PythonText.str(context.get("saga_name")))));

        assertEquals("custom system",
                library.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, defaultExtractContext()).getSystem());
        Map<String, Object> sagaContext = new HashMap<>();
        sagaContext.put("saga_name", "test saga");
        assertEquals("test saga", library.build(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA, sagaContext).getUser());
    }

    @Test
    void anOverrideCanWrapTheDefaultBuilder() {
        ChatPromptBuilder defaultBuilder = PromptLibrary.getDefaultBuilder(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE);
        PromptLibrary library = PromptLibrary.create(overrides(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE,
                context -> defaultBuilder.build(context).withSystem("prefix")));

        ChatPrompt prompt = library.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, defaultExtractContext());

        assertEquals("prefix", prompt.getSystem());
        assertEquals(ExtractNodesPrompts.extractMessage(defaultExtractContext()).getUser(), prompt.getUser());
    }

    @Test
    void asMessagesAppendsTheUnicodeNoteForOverrides() {
        PromptLibrary library = PromptLibrary.create(
                overrides(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, PromptLibraryTest::customExtractMessage));

        List<Message> messages = library.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, new HashMap<>())
                .asMessages();

        assertTrue(messages.get(0).getContent().endsWith(PromptHelpers.DO_NOT_ESCAPE_UNICODE));
        assertFalse(messages.get(1).getContent().contains(PromptHelpers.DO_NOT_ESCAPE_UNICODE));
    }

    @Test
    void anOverrideReturningNullThrows() {
        PromptLibrary library = PromptLibrary.create(overrides(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, c -> null));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> library.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, new HashMap<>()));
        assertTrue(ex.getMessage().contains("ChatPrompt"));
    }

    @Test
    void unknownOverrideGroupIsRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> PromptLibrary.create(overrides("nope.extract_message", PromptLibraryTest::customExtractMessage)));
        assertTrue(ex.getMessage().contains("Unknown prompt group"));
    }

    @Test
    void unknownOverrideFunctionIsRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> PromptLibrary.create(overrides("extract_nodes.nope", PromptLibraryTest::customExtractMessage)));
        assertTrue(ex.getMessage().contains("Unknown prompt function"));
    }

    @Test
    void nullOverrideBuilderIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> PromptLibrary.create(overrides(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, null)));
    }

    @Test
    void promptNamesWithoutAGroupAreRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> PromptLibrary.DEFAULT.getBuilder("extract_message"));
        assertTrue(ex.getMessage().contains("expected group.method"));
    }

    @Test
    void defaultLibraryExposesEveryGroupAndFunction() {
        for (Map.Entry<String, List<String>> group : PromptLibrary.PROMPT_GROUPS.entrySet()) {
            for (String function : group.getValue()) {
                assertNotNull(PromptLibrary.DEFAULT.getBuilder(group.getKey() + "." + function));
            }
        }
    }

    @Test
    void promptSpecsAreFixed() {
        PromptSpec spec = PromptLibrary.BUILTIN_SPECS.get(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE);

        assertEquals(ExtractedEntities.class, spec.getResponseModel());
        assertFalse(spec.isDynamicSchema());
        assertTrue(PromptLibrary.BUILTIN_SPECS.get(PromptNames.EXTRACT_NODES_EXTRACT_ATTRIBUTES).isDynamicSchema());
    }

    // test_prompt_names.py: the name list, the groups and the specs stay in sync.
    @Test
    void promptNamesMatchBuiltinSpecs() {
        assertEquals(new TreeSet<>(PromptNames.ALL), new TreeSet<>(PromptLibrary.BUILTIN_SPECS.keySet()));
        assertEquals(PromptNames.ALL.size(), PromptLibrary.BUILTIN_SPECS.size());
    }

    @Test
    void promptGroupNamesMatchPromptGroups() {
        assertEquals(new TreeSet<>(PromptGroupNames.ALL), new TreeSet<>(PromptLibrary.PROMPT_GROUPS.keySet()));
        List<String> flattened = PromptGroupNames.ALL.stream()
                .flatMap(g -> PromptLibrary.PROMPT_GROUPS.get(g).stream().map(f -> g + "." + f))
                .collect(Collectors.toList());
        assertEquals(PromptNames.ALL, flattened);
    }

    // test_complete_prompt.py / lib.resolve_response_model.
    @Test
    void resolveResponseModelReturnsTheFixedSchema() {
        assertEquals(ExtractedEntities.class,
                PromptLibrary.resolveResponseModel(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE));
        assertEquals(ExtractedEntities.class,
                PromptLibrary.resolveResponseModel(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, ExtractedEntities.class));
        assertNull(PromptLibrary.resolveResponseModel(PromptNames.DEDUPE_NODES_NODE_LIST));
    }

    @Test
    void resolveResponseModelRejectsADifferentSchema() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> PromptLibrary.resolveResponseModel(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE,
                        EdgeDuplicate.class));
        assertTrue(ex.getMessage().contains("schema overrides are not allowed"));
    }

    @Test
    void resolveResponseModelRequiresASchemaForDynamicPrompts() {
        assertThrows(IllegalArgumentException.class,
                () -> PromptLibrary.resolveResponseModel(PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES));
        assertEquals(EdgeDuplicate.class,
                PromptLibrary.resolveResponseModel(PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES, EdgeDuplicate.class));
    }

    @Test
    void resolveResponseModelRejectsUnknownNames() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> PromptLibrary.resolveResponseModel("extract_nodes.nope"));
        assertTrue(ex.getMessage().contains("Unknown prompt_name"));
    }

    // test_legacy_prompt_compatibility.py: ChatPrompt shape checks.
    @ParameterizedTest
    @ValueSource(strings = {"", "system", "user,system", "assistant,user", "system,user,user"})
    void chatPromptRejectsInvalidMessageShapes(String roles) {
        List<Message> messages = new ArrayList<>();
        for (String role : roles.split(",")) {
            if (!role.isEmpty()) {
                messages.add(new Message(role, role));
            }
        }

        assertThrows(IllegalArgumentException.class, () -> ChatPrompt.fromMessages(messages));
    }

    @Test
    void chatPromptFromMessagesCopiesContentWithoutUnicodeNote() {
        ChatPrompt prompt = ChatPrompt.fromMessages(
                List.of(new Message("system", "system prompt"), new Message("user", "user prompt")));

        assertEquals("system prompt", prompt.getSystem());
        assertEquals("user prompt", prompt.getUser());
        assertEquals("system prompt", prompt.asMessages(false).get(0).getContent());
        assertEquals("system prompt" + PromptHelpers.DO_NOT_ESCAPE_UNICODE, prompt.asMessages().get(0).getContent());
        assertEquals(List.of("system", "user"),
                prompt.asMessages().stream().map(Message::getRole).collect(Collectors.toList()));
    }

    @Test
    void missingContextKeysThrowNoSuchElement() {
        NoSuchElementException ex = assertThrows(NoSuchElementException.class,
                () -> PromptLibrary.DEFAULT.build(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, new HashMap<>()));
        assertTrue(ex.getMessage().contains("entity_types"));
    }

    @Test
    void sagaPromptUsesDefaultsForMissingKeys() {
        ChatPrompt prompt = SummarizeSagasPrompts.summarizeSaga(new HashMap<>());

        assertTrue(prompt.getUser().contains("factual knowledge brief for the topic \"Unknown\""));
        assertTrue(prompt.getUser().contains("<MESSAGES>\n(no messages)\n</MESSAGES>"));
        assertFalse(prompt.getUser().contains("EXISTING_KNOWLEDGE"));
    }

    @Test
    void summaryConstantMatchesItsTextForm() {
        assertEquals(Snippets.MAX_SUMMARY_CHARS_TEXT, Integer.toString(Snippets.MAX_SUMMARY_CHARS));
    }
}
