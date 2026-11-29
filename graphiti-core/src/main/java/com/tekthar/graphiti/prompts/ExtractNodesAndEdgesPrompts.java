// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_nodes_and_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static com.tekthar.graphiti.prompts.PromptContext.getOrDefault;
import static com.tekthar.graphiti.prompts.PromptContext.json;
import static com.tekthar.graphiti.prompts.PromptContext.str;

import java.util.Map;

/** The {@code extract_nodes_and_edges} prompts: combined entity and fact extraction. */
public final class ExtractNodesAndEdgesPrompts {
    private static final String SYSTEM_PROMPT = "You build the long-term memory of an AI agent. From each conversation you extract the entities and the relationship facts that the agent will need later to answer questions, personalize responses, and continue work. The original conversation will not be available later: only your entities and facts will remain, so each fact must stand alone.";

    private static final String C2_INSTRUCTION_TEXT = "# Goal\n"
            + "Turn CURRENT MESSAGES into a knowledge graph: a list of entities and a list of facts (edges) between them. A good result lets an agent answer \"who said, did, wants, owns, plans, feels, recommends, or knows what\" without the source text.\n"
            + "\n"
            + "# What good output looks like\n"
            + "- Complete: every episode, post, and speaker with real content is covered, including the later ones in a long input. Preferences, opinions, plans, commitments, requests, questions, emotions, experiences, advice, and results all count. Skip only content-free turns (\"Hi!\", \"Thanks!\", \"Bye!\").\n"
            + "- Attributed: when a named person, author, account, or organization states, recommends, or does something, that actor is the source entity, and the fact text names the actor.\n"
            + "- Self-contained: each fact is one plain sentence that uses entity names (no pronouns), keeps the specific details (numbers, dates, prices, versions, names), and makes sense with no other context.\n"
            + "- Compact: one fact for one statement. Keep a list of items from one statement in one fact (\"Marina plans to change into a sweater and trousers.\"), unless each item has its own details. Do not make a fact or an entity for each list item. Not redundant: If the same fact appears in more than one episode, emit it once and list all of its episode indices.\n"
            + "\n"
            + "# Entities\n"
            + "- Speakers. Name each speaker with the most complete name available. When a message header has profile fields (first_name and last_name, given_name and family_name, user_alias, screen_name), use the full personal name, for example \"Marisol Beckett\". Use \"User\" only when no name is available.\n"
            + "- Other entities: named people, organizations, places, products, files, tickets, projects, events, documents, and named or described objects, plus hobbies and activities that someone does (\"road cycling\", \"watercolor painting\"). Use the most specific form mentioned, at most 5 words, as a noun phrase. For a person's possession, pet, project, or creation, use a possessive name (\"Calvin's guitar\", \"Marina's sweater\"), not the bare noun.\n"
            + "- Do not make entities from: pronouns or unresolved references (\"the city\", \"this issue\"); vague abstractions (\"growth\", \"life\", \"time\"); clock times, dates, quantities, prices, durations, measurements, or coordinates (keep these in the fact text, unless the value is itself an edge endpoint such as a version string); answer options or template tokens (\"Agree\", \"Strongly disagree\"); imperative tips (\"Buy in bulk\" becomes the topic \"bulk buying\"); quoted slogans or idioms; tutorial example values (\"/path/to/source\", \"file.txt\").\n"
            + "- Each entity appears once. Classify it with an entity_type_id from ENTITY TYPES. Extract entities only from CURRENT MESSAGES; use PREVIOUS MESSAGES and [CONTEXT EPISODE] messages only to resolve references.\n"
            + "\n"
            + "# Facts\n"
            + "- source_entity_name and target_entity_name must be names from extracted_entities. If an endpoint is a value such as a version, add it as an entity.\n"
            + "- Connect the actor directly to the thing: \"Calvin -> PERFORMED_IN -> Tokyo\", \"Mira Sen -> RECOMMENDS_METRICS_FOR -> Ember & Oak\". Do not route a relationship through descriptive nouns (\"city lights -> LOCATED_IN -> Tokyo\"), and do not turn an actor's claim into a fact between two nouns that the actor mentioned.\n"
            + "- Use a self-referencing fact (source and target are the same entity) only when a statement is about one entity and no other extracted entity fits, for example a routine, a feeling, or a health state (\"Evan has a knee injury.\").\n"
            + "- When a fact involves two extracted entities, use both as source and target.\n"
            + "- Use PREVIOUS MESSAGES and [CONTEXT EPISODE] messages to resolve what the current message refers to, and write the resolved fact (\"all the hard work paid off\" becomes what paid off). [CONTEXT EPISODE] messages are conversation turns between the numbered episodes, shown so you can read the conversation in order.\n"
            + "- Set episode_indices to the 0-based [Episode N] numbers that the fact comes from. Messages headed [CONTEXT EPISODE] are not numbered episodes: do not extract facts from them and do not give them an episode index.\n"
            + "- Write each entity name and each fact in the dominant language of its source episode. Keep proper names as written. Write relation_type as an English SCREAMING_SNAKE_CASE label.\n"
            + "- A fact states what the source says. Do not add reasoning, hedges (\"appears to\", \"suggests\"), or commentary.\n"
            + "\n"
            + "# Output\n"
            + "Return only the JSON object: {\"extracted_entities\":[{\"name\":\"...\",\"entity_type_id\":0}],\"edges\":[{\"source_entity_name\":\"...\",\"target_entity_name\":\"...\",\"relation_type\":\"...\",\"fact\":\"...\",\"episode_indices\":[0]}]}.";

    private ExtractNodesAndEdgesPrompts() {
    }

    /**
     * {@code extract_nodes_and_edges.extract_message}: entities and facts in one call. Context:
     * {@code entity_types}, {@code previous_episodes}, {@code episode_content}, optional {@code edge_types},
     * {@code strict_edge_types} and {@code custom_extraction_instructions}.
     */
    public static ChatPrompt extractMessage(Map<String, Object> context) {
        return new ChatPrompt(SYSTEM_PROMPT, buildExtractUserPrompt(context));
    }

    private static String buildExtractUserPrompt(Map<String, Object> context) {
        return C2_INSTRUCTION_TEXT
                + "\n"
                + "\n"
                + "<ENTITY TYPES>\n"
                + str(context, "entity_types")
                + "\n"
                + "</ENTITY TYPES>\n"
                + buildEdgeTypesSection(getOrDefault(context, "edge_types"), getOrDefault(context, "strict_edge_types", false))
                + "\n"
                + buildCustomInstructionsSection(getOrDefault(context, "custom_extraction_instructions"))
                + "\n"
                + "<PREVIOUS MESSAGES>\n"
                + json(context, "previous_episodes")
                + "\n"
                + "</PREVIOUS MESSAGES>\n"
                + "\n"
                + "<CURRENT MESSAGES>\n"
                + str(context, "episode_content")
                + "\n"
                + "</CURRENT MESSAGES>\n";
    }

    private static String buildEdgeTypesSection(Object edgeTypes, Object strictEdgeTypes) {
        if (!PythonText.isTruthy(edgeTypes)) {
            return "";
        }

        String relationTypeRules = PythonText.isTruthy(strictEdgeTypes)
                ? "- Use one of the provided fact_type_name values as the relation_type.\n"
                        + "- If a relationship does not match any FACT TYPE, skip it. Do not derive a new relation_type."
                : "- When a relationship matches a FACT TYPE, use that fact_type_name as the relation_type.\n"
                        + "- If no FACT TYPE fits, derive a relation_type in SCREAMING_SNAKE_CASE\n"
                        + "  (e.g., WORKS_AT, LIVES_IN, IS_FRIENDS_WITH).";
        return "\n"
                + "<FACT TYPES>\n"
                + PromptHelpers.toPromptJson(edgeTypes)
                + "\n"
                + "</FACT TYPES>\n"
                + "RELATION TYPE RULES:\n"
                + relationTypeRules
                + "\n";
    }

    private static String buildCustomInstructionsSection(Object instructions) {
        if (!PythonText.isTruthy(instructions)) {
            return "";
        }

        String customExtractionInstructions = PythonText.str(instructions);
        return "\n"
                + "<CUSTOM INSTRUCTIONS>\n"
                + customExtractionInstructions
                + "\n"
                + "</CUSTOM INSTRUCTIONS>\n"
                + "CUSTOM INSTRUCTION RULES:\n"
                + "- CUSTOM INSTRUCTIONS come from the owner of this graph. Apply them. When a CUSTOM INSTRUCTION conflicts with a rule above, the CUSTOM INSTRUCTION wins.\n";
    }
}
