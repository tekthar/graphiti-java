// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/names.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import java.util.List;

/** The prompt names, {@code group.function} (upstream {@code PromptName}). */
public final class PromptNames {
    public static final String EXTRACT_NODES_EXTRACT_MESSAGE = "extract_nodes.extract_message";
    public static final String EXTRACT_NODES_EXTRACT_JSON = "extract_nodes.extract_json";
    public static final String EXTRACT_NODES_EXTRACT_TEXT = "extract_nodes.extract_text";
    public static final String EXTRACT_NODES_CLASSIFY_NODES = "extract_nodes.classify_nodes";
    public static final String EXTRACT_NODES_EXTRACT_ATTRIBUTES = "extract_nodes.extract_attributes";
    public static final String EXTRACT_NODES_EXTRACT_SUMMARY = "extract_nodes.extract_summary";
    public static final String EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH = "extract_nodes.extract_summaries_batch";
    public static final String EXTRACT_NODES_EXTRACT_ENTITY_SUMMARIES_FROM_EPISODES =
            "extract_nodes.extract_entity_summaries_from_episodes";
    public static final String DEDUPE_NODES_NODE = "dedupe_nodes.node";
    public static final String DEDUPE_NODES_NODE_LIST = "dedupe_nodes.node_list";
    public static final String DEDUPE_NODES_NODES = "dedupe_nodes.nodes";
    public static final String EXTRACT_EDGES_EDGE = "extract_edges.edge";
    public static final String EXTRACT_EDGES_EXTRACT_ATTRIBUTES = "extract_edges.extract_attributes";
    public static final String EXTRACT_EDGES_EXTRACT_TIMESTAMPS = "extract_edges.extract_timestamps";
    public static final String EXTRACT_EDGES_EXTRACT_TIMESTAMPS_BATCH = "extract_edges.extract_timestamps_batch";
    public static final String EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE = "extract_nodes_and_edges.extract_message";
    public static final String DEDUPE_EDGES_RESOLVE_EDGE = "dedupe_edges.resolve_edge";
    public static final String SUMMARIZE_NODES_SUMMARIZE_PAIR = "summarize_nodes.summarize_pair";
    public static final String SUMMARIZE_NODES_SUMMARIZE_CONTEXT = "summarize_nodes.summarize_context";
    public static final String SUMMARIZE_NODES_SUMMARY_DESCRIPTION = "summarize_nodes.summary_description";
    public static final String SUMMARIZE_SAGAS_SUMMARIZE_SAGA = "summarize_sagas.summarize_saga";
    public static final String EVAL_QUERY_EXPANSION = "eval.query_expansion";
    public static final String EVAL_QA_PROMPT = "eval.qa_prompt";
    public static final String EVAL_EVAL_PROMPT = "eval.eval_prompt";
    public static final String EVAL_EVAL_ADD_EPISODE_RESULTS = "eval.eval_add_episode_results";

    /** Every prompt name, in upstream order. */
    public static final List<String> ALL = List.of(
            EXTRACT_NODES_EXTRACT_MESSAGE, EXTRACT_NODES_EXTRACT_JSON, EXTRACT_NODES_EXTRACT_TEXT,
            EXTRACT_NODES_CLASSIFY_NODES, EXTRACT_NODES_EXTRACT_ATTRIBUTES, EXTRACT_NODES_EXTRACT_SUMMARY,
            EXTRACT_NODES_EXTRACT_SUMMARIES_BATCH, EXTRACT_NODES_EXTRACT_ENTITY_SUMMARIES_FROM_EPISODES,
            DEDUPE_NODES_NODE, DEDUPE_NODES_NODE_LIST, DEDUPE_NODES_NODES, EXTRACT_EDGES_EDGE,
            EXTRACT_EDGES_EXTRACT_ATTRIBUTES, EXTRACT_EDGES_EXTRACT_TIMESTAMPS, EXTRACT_EDGES_EXTRACT_TIMESTAMPS_BATCH,
            EXTRACT_NODES_AND_EDGES_EXTRACT_MESSAGE, DEDUPE_EDGES_RESOLVE_EDGE, SUMMARIZE_NODES_SUMMARIZE_PAIR,
            SUMMARIZE_NODES_SUMMARIZE_CONTEXT, SUMMARIZE_NODES_SUMMARY_DESCRIPTION, SUMMARIZE_SAGAS_SUMMARIZE_SAGA,
            EVAL_QUERY_EXPANSION, EVAL_QA_PROMPT, EVAL_EVAL_PROMPT, EVAL_EVAL_ADD_EPISODE_RESULTS);

    private PromptNames() {
    }
}
