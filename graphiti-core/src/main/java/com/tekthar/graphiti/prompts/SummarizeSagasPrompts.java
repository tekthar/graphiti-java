// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/summarize_sagas.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static com.tekthar.graphiti.prompts.PromptContext.getOrDefault;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The {@code summarize_sagas} prompts: saga summaries. */
public final class SummarizeSagasPrompts {
    private SummarizeSagasPrompts() {
    }

    /**
     * {@code summarize_sagas.summarize_saga}: a knowledge brief for a saga. Context (all optional): {@code saga_name},
     * {@code existing_summary}, {@code episodes} (a list of strings).
     */
    public static ChatPrompt summarizeSaga(Map<String, Object> context) {
        String sagaName = PythonText.str(getOrDefault(context, "saga_name", "Unknown"));
        Object existingSummaryValue = getOrDefault(context, "existing_summary", "");
        Object episodes = getOrDefault(context, "episodes", List.of());

        String episodesText = PythonText.isTruthy(episodes) ? joinStrings("\n---\n", episodes) : "(no messages)";

        String existingSummarySection = "";
        if (PythonText.isTruthy(existingSummaryValue)) {
            String existingSummary = PythonText.str(existingSummaryValue);
            existingSummarySection = "\n"
                    + "<EXISTING_KNOWLEDGE>\n"
                    + existingSummary
                    + "\n"
                    + "</EXISTING_KNOWLEDGE>\n"
                    + "The EXISTING_KNOWLEDGE contains previously extracted facts. Merge any new facts from MESSAGES into it. When newer messages contradict older facts, prefer the newer fact. If MESSAGES add no new durable facts, return the existing knowledge unchanged.\n";
        }

        return new ChatPrompt(
                "You extract durable knowledge from message threads. Output a factual knowledge brief \u2014 facts, decisions, preferences, plans, entities, and relationships \u2014 that stands alone without reference to the original messages. Stay under "
                        + Snippets.MAX_SUMMARY_CHARS_TEXT
                        + " characters.",
                "NEVER use meta-language verbs: \"mentioned\", \"discussed\", \"noted\", \"stated\", \"described\", \"referenced\", \"indicated\", \"reported\", \"talked about\", \"brought up\" \u2014 these describe conversational dynamics, not knowledge. State facts directly instead.\n"
                        + "NEVER refer to the messages, conversation, thread, or participants' communicative acts. The output must read as if no conversation happened \u2014 only the facts matter.\n"
                        + "NEVER begin with \"This conversation\", \"The thread\", \"In this thread\", or \"The discussion\".\n"
                        + "NEVER infer preferences or habits from a single passing mention. When a person explicitly states a preference (\"I prefer X\", \"I love X\", \"I always do X\"), capture it as a stated preference attributed to that person.\n"
                        + "\n"
                        + "Your task: extract all durable knowledge from the MESSAGES below and produce a factual knowledge brief for the topic \""
                        + sagaName
                        + "\".\n"
                        + "\n"
                        + "Capture explicitly stated:\n"
                        + "- Facts and concrete details (names, dates, numbers, locations)\n"
                        + "- Decisions and their outcomes\n"
                        + "- Preferences and requirements (when a person explicitly claims them)\n"
                        + "- Plans, next steps, and commitments\n"
                        + "- Relationships between entities (who works where, who owns what)\n"
                        + "- State changes (what was X, now is Y)\n"
                        + "\n"
                        + "Write 2-6 dense sentences. Use third person. Preserve all names, dates, counts, and temporal qualifiers. Lead with the most important fact or decision.\n"
                        + existingSummarySection
                        + "\n"
                        + "<MESSAGES>\n"
                        + episodesText
                        + "\n"
                        + "</MESSAGES>\n"
                        + "\n"
                        + "<EXAMPLES>\n"
                        + "MESSAGES: \"Jordan: We decided to move the deployment to March 15 instead of March 8. The staging environment isn't ready.\\n---\\nPriya: Agreed. I'll update the client timeline. We also need to switch from PostgreSQL to CockroachDB for the multi-region requirement.\"\n"
                        + "GOOD: \"Deployment moved from March 8 to March 15 because the staging environment is not ready. Priya owns updating the client timeline. The database is switching from PostgreSQL to CockroachDB to support the multi-region requirement.\"\n"
                        + "BAD: \"Jordan mentioned moving the deployment date. Priya discussed updating the timeline and talked about switching databases. The team noted staging issues.\"\n"
                        + "</EXAMPLES>\n"
                        + "\n"
                        + "<EXAMPLES>\n"
                        + "MESSAGES: \"Alex: I tried the new Thai place on Elm Street last night \u2014 the pad see ew was incredible. Definitely going back.\\n---\\nMina: Oh nice, I've been wanting to try that. Is it the one next to the bookstore?\\n---\\nAlex: Yeah, Siam Kitchen. They're open until 11 PM on weekends.\"\n"
                        + "GOOD: \"Siam Kitchen is a Thai restaurant on Elm Street, next to a bookstore, open until 11 PM on weekends. Alex considers the pad see ew excellent.\"\n"
                        + "BAD: \"Alex mentioned trying a new Thai place and discussed the pad see ew. Mina asked about the location. Alex noted it was Siam Kitchen and stated the weekend hours.\"\n"
                        + "</EXAMPLES>\n"
                        + "\n"
                        + "<EXAMPLES>\n"
                        + "MESSAGES: \"Sam: I really prefer working in the mornings \u2014 I'm way more productive before noon.\\n---\\nDana: Same. I've been blocking 9-11 AM for deep work. Also, I can't stand Jira \u2014 can we move the tracker to Linear?\\n---\\nSam: Fine by me. I'll set up the workspace.\"\n"
                        + "GOOD: \"Sam prefers morning work and reports higher productivity before noon. Dana blocks 9-11 AM for deep work. Dana prefers Linear over Jira for issue tracking. Sam is setting up the Linear workspace.\"\n"
                        + "BAD: \"Sam and Dana discussed their work preferences. They talked about morning productivity and mentioned switching from Jira to Linear.\"\n"
                        + "</EXAMPLES>\n");
    }

    private static String joinStrings(String separator, Object items) {
        List<Object> values;
        if (items instanceof String) {
            // Python iterates a string by character.
            String s = (String) items;
            List<Object> characters = new ArrayList<>();
            s.codePoints().forEach(cp -> characters.add(new String(Character.toChars(cp))));
            values = characters;
        } else {
            values = items == null ? null : PythonText.sequenceItems(items);
            if (values == null) {
                throw new IllegalArgumentException("The 'episodes' context value must be a list of strings.");
            }
        }
        List<String> strings = new ArrayList<>(values.size());
        for (Object value : values) {
            Object normalized = PythonText.normalize(value);
            if (!(normalized instanceof String)) {
                throw new IllegalArgumentException("The 'episodes' context value must be a list of strings.");
            }
            strings.add((String) normalized);
        }
        return String.join(separator, strings);
    }
}
