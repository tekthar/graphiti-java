// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/lib.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The prompts, by name ({@code group.function}, see {@link PromptNames}), with optional per-instance overrides of
 * individual prompts' text. Response schemas are fixed and cannot be overridden.
 *
 * <p>Upstream exposes the library as attribute groups ({@code library.extract_nodes.extract_message(context)}), with
 * {@code create_prompt_library} for overrides. Here a library is a single lookup by prompt name: {@link #build} or
 * {@link #getBuilder}. The built-in prompts are also callable directly, for example
 * {@link ExtractNodesPrompts#extractMessage}.
 */
public final class PromptLibrary {
    private static final String CHAT_PROMPT_MIGRATION_NOTE = "Prompt overrides must return ChatPrompt(system=..., "
            + "user=...). Returning list[Message] is no longer supported.";

    private static final Map<String, ChatPromptBuilder> DEFAULT_BUILDERS = defaultBuilders();

    /** The built-in prompts, with no overrides. */
    public static final PromptLibrary DEFAULT = new PromptLibrary(Collections.emptyMap());

    /** The prompt groups and the functions in each, in upstream order (upstream {@code PROMPT_GROUPS}). */
    public static final Map<String, List<String>> PROMPT_GROUPS = promptGroups();

    /** The fixed response schema of every prompt (upstream {@code BUILTIN_PROMPT_SPECS}). */
    public static final Map<String, PromptSpec> BUILTIN_SPECS = builtinSpecs();

    private final Map<String, ChatPromptBuilder> overrides;

    private PromptLibrary(Map<String, ChatPromptBuilder> overrides) {
        this.overrides = overrides;
    }

    /** The default library. */
    public static PromptLibrary create() {
        return DEFAULT;
    }

    /**
     * Creates a library from the built-in prompts with some prompts' text replaced (upstream
     * {@code create_prompt_library}).
     *
     * @param overrides replacement builders by prompt name ({@code group.function}), or {@code null} for the defaults
     * @throws IllegalArgumentException a name is not a known prompt, or a builder is {@code null}
     */
    public static PromptLibrary create(Map<String, ChatPromptBuilder> overrides) {
        if (overrides == null || overrides.isEmpty()) {
            return DEFAULT;
        }
        Map<String, ChatPromptBuilder> copy = new LinkedHashMap<>();
        for (Map.Entry<String, ChatPromptBuilder> entry : overrides.entrySet()) {
            validatePromptName(entry.getKey());
            if (entry.getValue() == null) {
                throw new IllegalArgumentException("Prompt override must be callable: " + entry.getKey());
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        return new PromptLibrary(Collections.unmodifiableMap(copy));
    }

    /**
     * Returns a copy of this library with more prompts overridden; later overrides win.
     *
     * @throws IllegalArgumentException a name is not a known prompt, or a builder is {@code null}
     */
    public PromptLibrary withOverrides(Map<String, ChatPromptBuilder> more) {
        Objects.requireNonNull(more, "overrides");
        Map<String, ChatPromptBuilder> merged = new LinkedHashMap<>(overrides);
        merged.putAll(more);
        return create(merged);
    }

    /** The names of the prompts this library overrides. */
    public Set<String> getOverriddenPrompts() {
        return overrides.keySet();
    }

    /** Whether this library overrides the prompt. */
    public boolean isOverridden(String promptName) {
        return overrides.containsKey(promptName);
    }

    /**
     * The builder for a prompt: the override if there is one, else the built-in prompt (upstream
     * {@code get_prompt_builder}). An override that returns {@code null} throws {@link IllegalStateException}.
     *
     * @param promptName the prompt name, such as {@code extract_nodes.extract_message}
     * @throws IllegalArgumentException the name is not a known prompt
     */
    public ChatPromptBuilder getBuilder(String promptName) {
        validatePromptName(promptName);
        ChatPromptBuilder builder = overrides.get(promptName);
        if (builder == null) {
            return DEFAULT_BUILDERS.get(promptName);
        }
        return context -> {
            ChatPrompt prompt = builder.build(context);
            if (prompt == null) {
                throw new IllegalStateException(
                        promptName + " must return ChatPrompt, got null. " + CHAT_PROMPT_MIGRATION_NOTE);
            }
            return prompt;
        };
    }

    /**
     * Builds a prompt from a context.
     *
     * @param promptName the prompt name, such as {@code extract_nodes.extract_message}
     * @param context the values the prompt is built from, by upstream's snake_case keys
     * @throws IllegalArgumentException the name is not a known prompt
     * @throws java.util.NoSuchElementException the context lacks a value the prompt needs
     */
    public ChatPrompt build(String promptName, Map<String, Object> context) {
        return getBuilder(promptName).build(context);
    }

    /**
     * The built-in builder for a prompt, ignoring overrides; useful to wrap the default text.
     *
     * @throws IllegalArgumentException the name is not a known prompt
     */
    public static ChatPromptBuilder getDefaultBuilder(String promptName) {
        validatePromptName(promptName);
        return DEFAULT_BUILDERS.get(promptName);
    }

    /** {@link #resolveResponseModel(String, Class)} without a caller model. */
    public static Class<?> resolveResponseModel(String promptName) {
        return resolveResponseModel(promptName, null);
    }

    /**
     * The response model for a prompt (upstream {@code resolve_response_model}): the fixed schema, or the caller's for
     * a prompt whose schema is dynamic.
     *
     * @param promptName the prompt name
     * @param responseModel the caller's response model; required for a dynamic-schema prompt, otherwise it may only
     *     repeat the fixed one
     * @return the response model, or {@code null} when the prompt has none
     * @throws IllegalArgumentException the name is unknown, a dynamic-schema prompt got no model, or the model differs
     *     from the fixed one
     */
    public static Class<?> resolveResponseModel(String promptName, Class<?> responseModel) {
        Objects.requireNonNull(promptName, "promptName");
        PromptSpec spec = BUILTIN_SPECS.get(promptName);
        if (spec == null) {
            throw new IllegalArgumentException("Unknown prompt_name: " + promptName);
        }
        if (spec.isDynamicSchema()) {
            if (responseModel == null) {
                throw new IllegalArgumentException(
                        "prompt " + promptName + " has dynamic_schema=True; response_model is required");
            }
            return responseModel;
        }
        if (responseModel != null && responseModel != spec.getResponseModel()) {
            throw new IllegalArgumentException("Prompt schema overrides are not allowed for " + promptName + ": got "
                    + responseModel.getSimpleName() + ", expected "
                    + (spec.getResponseModel() == null ? "None" : spec.getResponseModel().getSimpleName()));
        }
        return spec.getResponseModel();
    }

    private static void validatePromptName(String promptName) {
        Objects.requireNonNull(promptName, "promptName");
        int dot = promptName.indexOf('.');
        if (dot < 0) {
            throw new IllegalArgumentException("Invalid prompt_name (expected group.method): " + promptName);
        }
        String group = promptName.substring(0, dot);
        String function = promptName.substring(dot + 1);
        List<String> functions = PROMPT_GROUPS.get(group);
        if (functions == null) {
            throw new IllegalArgumentException("Unknown prompt group: " + group);
        }
        if (!functions.contains(function)) {
            throw new IllegalArgumentException("Unknown prompt function for group " + group + ": " + function);
        }
    }

    private static Map<String, ChatPromptBuilder> defaultBuilders() {
        Map<String, ChatPromptBuilder> m = new LinkedHashMap<>();
        m.put(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, ExtractNodesPrompts::extractMessage);
        m.put(PromptNames.EXTRACT_NODES_EXTRACT_JSON, ExtractNodesPrompts::extractJson);
        m.put(PromptNames.EXTRACT_NODES_EXTRACT_TEXT, ExtractNodesPrompts::extractText);
        m.put(PromptNames.EXTRACT_NODES_CLASSIFY_NODES, ExtractNodesPrompts::classifyNodes);
        m.put(PromptNames.EXTRACT_NODES_EXTRACT_ATTRIBUTES, ExtractNodesPrompts::extractAttributes);
        m.put(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARY, ExtractNodesPrompts::extractSummary);
        m.put(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH, ExtractNodesPrompts::extractSummariesBatch);
        m.put(PromptNames.EXTRACT_NODES_EXTRACT_ENTITY_SUMMARIES_FROM_EPISODES,
                ExtractNodesPrompts::extractEntitySummariesFromEpisodes);
        m.put(PromptNames.DEDUPE_NODES_NODE, DedupeNodesPrompts::node);
        m.put(PromptNames.DEDUPE_NODES_NODE_LIST, DedupeNodesPrompts::nodeList);
        m.put(PromptNames.DEDUPE_NODES_NODES, DedupeNodesPrompts::nodes);
        m.put(PromptNames.EXTRACT_EDGES_EDGE, ExtractEdgesPrompts::edge);
        m.put(PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES, ExtractEdgesPrompts::extractAttributes);
        m.put(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, ExtractEdgesPrompts::extractTimestamps);
        m.put(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS_BATCH, ExtractEdgesPrompts::extractTimestampsBatch);
        m.put(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE, ExtractNodesAndEdgesPrompts::extractMessage);
        m.put(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, DedupeEdgesPrompts::resolveEdge);
        m.put(PromptNames.SUMMARIZE_NODES_SUMMARIZE_PAIR, SummarizeNodesPrompts::summarizePair);
        m.put(PromptNames.SUMMARIZE_NODES_SUMMARIZE_CONTEXT, SummarizeNodesPrompts::summarizeContext);
        m.put(PromptNames.SUMMARIZE_NODES_SUMMARY_DESCRIPTION, SummarizeNodesPrompts::summaryDescription);
        m.put(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA, SummarizeSagasPrompts::summarizeSaga);
        m.put(PromptNames.EVAL_QUERY_EXPANSION, EvalPrompts::queryExpansion);
        m.put(PromptNames.EVAL_QA_PROMPT, EvalPrompts::qaPrompt);
        m.put(PromptNames.EVAL_EVAL_PROMPT, EvalPrompts::evalPrompt);
        m.put(PromptNames.EVAL_EVAL_ADD_EPISODE_RESULTS, EvalPrompts::evalAddEpisodeResults);
        return Collections.unmodifiableMap(m);
    }

    private static Map<String, List<String>> promptGroups() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put(PromptGroupNames.EXTRACT_NODES, List.of("extract_message", "extract_json", "extract_text",
                "classify_nodes", "extract_attributes", "extract_summary", "extract_summaries_batch",
                "extract_entity_summaries_from_episodes"));
        m.put(PromptGroupNames.DEDUPE_NODES, List.of("node", "node_list", "nodes"));
        m.put(PromptGroupNames.EXTRACT_EDGES,
                List.of("edge", "extract_attributes", "extract_timestamps", "extract_timestamps_batch"));
        m.put(PromptGroupNames.EXTRACT_NODES_AND_EDGES, List.of("extract_message"));
        m.put(PromptGroupNames.DEDUPE_EDGES, List.of("resolve_edge"));
        m.put(PromptGroupNames.SUMMARIZE_NODES, List.of("summarize_pair", "summarize_context", "summary_description"));
        m.put(PromptGroupNames.SUMMARIZE_SAGAS, List.of("summarize_saga"));
        m.put(PromptGroupNames.EVAL, List.of("query_expansion", "qa_prompt", "eval_prompt", "eval_add_episode_results"));
        return Collections.unmodifiableMap(m);
    }

    private static Map<String, PromptSpec> builtinSpecs() {
        PromptSpec[] specs = {
            new PromptSpec(PromptNames.EXTRACT_NODES_EXTRACT_MESSAGE, ExtractedEntities.class, false),
            new PromptSpec(PromptNames.EXTRACT_NODES_EXTRACT_TEXT, ExtractedEntities.class, false),
            new PromptSpec(PromptNames.EXTRACT_NODES_EXTRACT_JSON, ExtractedEntities.class, false),
            new PromptSpec(PromptNames.EXTRACT_NODES_CLASSIFY_NODES, null, false),
            new PromptSpec(PromptNames.EXTRACT_NODES_EXTRACT_ATTRIBUTES, null, true),
            new PromptSpec(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARY, null, false),
            new PromptSpec(PromptNames.EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH, SummarizedEntities.class, false),
            new PromptSpec(PromptNames.EXTRACT_NODES_EXTRACT_ENTITY_SUMMARIES_FROM_EPISODES, SummarizedEntities.class,
                    false),
            new PromptSpec(PromptNames.DEDUPE_NODES_NODE, NodeDuplicate.class, false),
            new PromptSpec(PromptNames.DEDUPE_NODES_NODE_LIST, null, false),
            new PromptSpec(PromptNames.DEDUPE_NODES_NODES, NodeResolutions.class, false),
            new PromptSpec(PromptNames.EXTRACT_EDGES_EDGE, ExtractedEdges.class, false),
            new PromptSpec(PromptNames.EXTRACT_EDGES_EXTRACT_ATTRIBUTES, null, true),
            new PromptSpec(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS, EdgeTimestamps.class, false),
            new PromptSpec(PromptNames.EXTRACT_EDGES_EXTRACT_TIMESTAMPS_BATCH, BatchEdgeTimestamps.class, false),
            new PromptSpec(PromptNames.EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE, CombinedExtraction.class, false),
            new PromptSpec(PromptNames.DEDUPE_EDGES_RESOLVE_EDGE, EdgeDuplicate.class, false),
            new PromptSpec(PromptNames.SUMMARIZE_NODES_SUMMARIZE_PAIR, Summary.class, false),
            new PromptSpec(PromptNames.SUMMARIZE_NODES_SUMMARIZE_CONTEXT, Summary.class, false),
            new PromptSpec(PromptNames.SUMMARIZE_NODES_SUMMARY_DESCRIPTION, SummaryDescription.class, false),
            new PromptSpec(PromptNames.SUMMARIZE_SAGAS_SUMMARIZE_SAGA, SagaSummary.class, false),
            new PromptSpec(PromptNames.EVAL_QUERY_EXPANSION, QueryExpansion.class, false),
            new PromptSpec(PromptNames.EVAL_QA_PROMPT, QAResponse.class, false),
            new PromptSpec(PromptNames.EVAL_EVAL_PROMPT, EvalResponse.class, false),
            new PromptSpec(PromptNames.EVAL_EVAL_ADD_EPISODE_RESULTS, EvalAddEpisodeResults.class, false),
        };
        Map<String, PromptSpec> m = new LinkedHashMap<>();
        for (PromptSpec spec : specs) {
            m.put(spec.getName(), spec);
        }
        return Collections.unmodifiableMap(m);
    }
}
