// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/summarize_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static com.tekthar.graphiti.prompts.PromptContext.json;
import static com.tekthar.graphiti.prompts.PromptContext.str;

import java.util.Map;

/** The {@code summarize_nodes} prompts: summaries of entities and communities. */
public final class SummarizeNodesPrompts {
    private SummarizeNodesPrompts() {
    }

    /** {@code summarize_nodes.summarize_pair}: combines summaries. Context: {@code node_summaries}. */
    public static ChatPrompt summarizePair(Map<String, Object> context) {
        return new ChatPrompt(
                "You are a helpful assistant that combines summaries into a single dense factual summary.",
                "\n"
                        + "        Synthesize the information from the following two summaries into a single information-dense summary.\n"
                        + "\n"
                        + "        IMPORTANT:\n"
                        + "        - Preserve all materially relevant names, roles, places, dates, counts, and changes over time that are explicitly supported.\n"
                        + "        - Prefer compact factual sentences over vague thematic phrasing.\n"
                        + "        - When the durable fact is the content of what was said, state the content directly instead of narrating that it was said.\n"
                        + "        - Use communication verbs only when the act of speaking, asking, sharing, presenting, or announcing is itself the important fact.\n"
                        + "        - Avoid filler verbs like \"mentioned\", \"described\", \"stated\", \"reported\", \"noted\", \"discussed\", \"referenced\", and \"indicated\" unless the communication act itself matters.\n"
                        + "        - SUMMARIES MUST BE LESS THAN "
                        + Snippets.MAX_SUMMARY_CHARS_TEXT
                        + " CHARACTERS.\n"
                        + "\n"
                        + "        Summaries:\n"
                        + "        "
                        + json(context, "node_summaries")
                        + "\n"
                        + "        ");
    }

    /**
     * {@code summarize_nodes.summarize_context}: an entity's summary from messages. Context: {@code previous_episodes},
     * {@code episode_content}, {@code node_name}, {@code node_summary}, {@code attributes}.
     */
    public static ChatPrompt summarizeContext(Map<String, Object> context) {
        return new ChatPrompt(
                "You are a helpful assistant that generates detailed, information-dense summaries and attributes from provided text.",
                "\n"
                        + "        Given the MESSAGES and the ENTITY name, create a summary for the ENTITY. Your summary must only use\n"
                        + "        information from the provided MESSAGES. Your summary should also only contain information relevant to the\n"
                        + "        provided ENTITY.\n"
                        + "\n"
                        + "        In addition, extract any values for the provided entity properties based on their descriptions.\n"
                        + "        If the value of the entity property cannot be found in the current context, set the value of the property to the Python value None.\n"
                        + "\n"
                        + "        "
                        + Snippets.SUMMARY_INSTRUCTIONS
                        + "\n"
                        + "\n"
                        + "        <MESSAGES>\n"
                        + "        "
                        + json(context, "previous_episodes")
                        + "\n"
                        + "        "
                        + json(context, "episode_content")
                        + "\n"
                        + "        </MESSAGES>\n"
                        + "\n"
                        + "        <ENTITY>\n"
                        + "        "
                        + str(context, "node_name")
                        + "\n"
                        + "        </ENTITY>\n"
                        + "\n"
                        + "        <ENTITY CONTEXT>\n"
                        + "        "
                        + str(context, "node_summary")
                        + "\n"
                        + "        </ENTITY CONTEXT>\n"
                        + "\n"
                        + "        <ATTRIBUTES>\n"
                        + "        "
                        + json(context, "attributes")
                        + "\n"
                        + "        </ATTRIBUTES>\n"
                        + "        ");
    }

    /** {@code summarize_nodes.summary_description}: describes a summary in one sentence. Context: {@code summary}. */
    public static ChatPrompt summaryDescription(Map<String, Object> context) {
        return new ChatPrompt(
                "You are a helpful assistant that describes provided contents in a single sentence.",
                "\n"
                        + "        Create a short one sentence description of the summary that explains what kind of information is summarized.\n"
                        + "        Summaries must be under "
                        + Snippets.MAX_SUMMARY_CHARS_TEXT
                        + " characters.\n"
                        + "\n"
                        + "        Summary:\n"
                        + "        "
                        + json(context, "summary")
                        + "\n"
                        + "        ");
    }
}
