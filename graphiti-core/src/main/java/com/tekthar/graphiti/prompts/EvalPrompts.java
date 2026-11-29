// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/eval.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static com.tekthar.graphiti.prompts.PromptContext.json;
import static com.tekthar.graphiti.prompts.PromptContext.str;

import java.util.Map;

/** The {@code eval} prompts, used to evaluate Graphiti. */
public final class EvalPrompts {
    private EvalPrompts() {
    }

    /** {@code eval.query_expansion}: rephrases a question as a search query. Context: {@code query}. */
    public static ChatPrompt queryExpansion(Map<String, Object> context) {
        String sysPrompt = "You are an expert at rephrasing questions into queries used in a database retrieval system";

        String userPrompt = "\n"
                + "    Bob is asking Alice a question, are you able to rephrase the question into a simpler one about Alice in the third person\n"
                + "    that maintains the relevant context?\n"
                + "    <QUESTION>\n"
                + "    "
                + json(context, "query")
                + "\n"
                + "    </QUESTION>\n"
                + "    ";
        return new ChatPrompt(sysPrompt, userPrompt);
    }

    /**
     * {@code eval.qa_prompt}: answers a question from entity summaries and facts. Context: {@code entity_summaries},
     * {@code facts}, {@code query}.
     */
    public static ChatPrompt qaPrompt(Map<String, Object> context) {
        String sysPrompt = "You are Alice and should respond to all questions from the first person perspective of Alice";

        String userPrompt = "\n"
                + "    Your task is to briefly answer the question in the way that you think Alice would answer the question.\n"
                + "    You are given the following entity summaries and facts to help you determine the answer to your question.\n"
                + "    <ENTITY_SUMMARIES>\n"
                + "    "
                + json(context, "entity_summaries")
                + "\n"
                + "    </ENTITY_SUMMARIES>\n"
                + "    <FACTS>\n"
                + "    "
                + json(context, "facts")
                + "\n"
                + "    </FACTS>\n"
                + "    <QUESTION>\n"
                + "    "
                + str(context, "query")
                + "\n"
                + "    </QUESTION>\n"
                + "    ";
        return new ChatPrompt(sysPrompt, userPrompt);
    }

    /**
     * {@code eval.eval_prompt}: judges an answer against a gold answer. Context: {@code query}, {@code answer},
     * {@code response}.
     */
    public static ChatPrompt evalPrompt(Map<String, Object> context) {
        String sysPrompt = "You are a judge that determines if answers to questions match a gold standard answer";

        String userPrompt = "\n"
                + "    Given the QUESTION and the gold standard ANSWER determine if the RESPONSE to the question is correct or incorrect.\n"
                + "    Although the RESPONSE may be more verbose, mark it as correct as long as it references the same topic \n"
                + "    as the gold standard ANSWER. Also include your reasoning for the grade.\n"
                + "    <QUESTION>\n"
                + "    "
                + str(context, "query")
                + "\n"
                + "    </QUESTION>\n"
                + "    <ANSWER>\n"
                + "    "
                + str(context, "answer")
                + "\n"
                + "    </ANSWER>\n"
                + "    <RESPONSE>\n"
                + "    "
                + str(context, "response")
                + "\n"
                + "    </RESPONSE>\n"
                + "    ";
        return new ChatPrompt(sysPrompt, userPrompt);
    }

    /**
     * {@code eval.eval_add_episode_results}: compares a baseline and a candidate extraction. Context:
     * {@code previous_messages}, {@code message}, {@code baseline}, {@code candidate}.
     */
    public static ChatPrompt evalAddEpisodeResults(Map<String, Object> context) {
        String sysPrompt = "You are a judge that determines whether a baseline graph building result from a list of messages is better\n"
                + "        than a candidate graph building result based on the same messages.";

        String userPrompt = "\n"
                + "    Given the following PREVIOUS MESSAGES and MESSAGE, determine if the BASELINE graph data extracted from the \n"
                + "    conversation is higher quality than the CANDIDATE graph data extracted from the conversation.\n"
                + "    \n"
                + "    Return False if the BASELINE extraction is better, and True otherwise. If the CANDIDATE extraction and\n"
                + "    BASELINE extraction are nearly identical in quality, return True. Add your reasoning for your decision to the reasoning field\n"
                + "    \n"
                + "    <PREVIOUS MESSAGES>\n"
                + "    "
                + str(context, "previous_messages")
                + "\n"
                + "    </PREVIOUS MESSAGES>\n"
                + "    <MESSAGE>\n"
                + "    "
                + str(context, "message")
                + "\n"
                + "    </MESSAGE>\n"
                + "    \n"
                + "    <BASELINE>\n"
                + "    "
                + str(context, "baseline")
                + "\n"
                + "    </BASELINE>\n"
                + "    \n"
                + "    <CANDIDATE>\n"
                + "    "
                + str(context, "candidate")
                + "\n"
                + "    </CANDIDATE>\n"
                + "    ";
        return new ChatPrompt(sysPrompt, userPrompt);
    }
}
