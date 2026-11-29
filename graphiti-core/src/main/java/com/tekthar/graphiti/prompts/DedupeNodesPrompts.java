// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/dedupe_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static com.tekthar.graphiti.prompts.PromptContext.get;
import static com.tekthar.graphiti.prompts.PromptContext.json;
import static com.tekthar.graphiti.prompts.PromptContext.str;

import java.util.Map;

/** The {@code dedupe_nodes} prompts: entity resolution. */
public final class DedupeNodesPrompts {
    private DedupeNodesPrompts() {
    }

    /**
     * {@code dedupe_nodes.node}: resolves one extracted entity against existing ones. Context:
     * {@code previous_episodes}, {@code episode_content}, {@code extracted_node}, {@code entity_type_description},
     * {@code existing_nodes}.
     */
    public static ChatPrompt node(Map<String, Object> context) {
        return new ChatPrompt(
                "You are an entity deduplication assistant. NEVER fabricate entity names or mark distinct entities as duplicates.",
                "\n"
                        + "<PREVIOUS MESSAGES>\n"
                        + json(context, "previous_episodes")
                        + "\n"
                        + "</PREVIOUS MESSAGES>\n"
                        + "\n"
                        + "<CURRENT MESSAGE>\n"
                        + str(context, "episode_content")
                        + "\n"
                        + "</CURRENT MESSAGE>\n"
                        + "\n"
                        + "<NEW ENTITY>\n"
                        + json(context, "extracted_node")
                        + "\n"
                        + "</NEW ENTITY>\n"
                        + "\n"
                        + "<ENTITY TYPE DESCRIPTION>\n"
                        + json(context, "entity_type_description")
                        + "\n"
                        + "</ENTITY TYPE DESCRIPTION>\n"
                        + "\n"
                        + "<EXISTING ENTITIES>\n"
                        + json(context, "existing_nodes")
                        + "\n"
                        + "</EXISTING ENTITIES>\n"
                        + "\n"
                        + "Entities should only be considered duplicates if they refer to the *same real-world object or concept*.\n"
                        + "Semantic Equivalence: if a descriptive label in EXISTING ENTITIES clearly refers to a named entity in context, treat them as duplicates.\n"
                        + "\n"
                        + "NEVER mark entities as duplicates if:\n"
                        + "- They are related but distinct.\n"
                        + "- They have similar names or purposes but refer to separate instances or concepts.\n"
                        + "\n"
                        + "Task:\n"
                        + "1. Compare the NEW ENTITY against each EXISTING ENTITY (identified by `candidate_id`).\n"
                        + "2. If it refers to the same real-world object or concept, return the `candidate_id` of that match.\n"
                        + "3. Return `duplicate_candidate_id = -1` when there is no match or you are unsure.\n"
                        + "\n"
                        + "<EXAMPLE>\n"
                        + "NEW ENTITY: \"Sam\" (Person)\n"
                        + "EXISTING ENTITIES: [{\"candidate_id\": 0, \"name\": \"Sam\", \"entity_types\": [\"Person\"], \"summary\": \"Sam enjoys hiking and photography\"}]\n"
                        + "Result: duplicate_candidate_id = 0 (same person referenced in conversation)\n"
                        + "\n"
                        + "NEW ENTITY: \"NYC\"\n"
                        + "EXISTING ENTITIES: [{\"candidate_id\": 0, \"name\": \"New York City\", \"entity_types\": [\"Location\"]}, {\"candidate_id\": 1, \"name\": \"New York Knicks\", \"entity_types\": [\"Organization\"]}]\n"
                        + "Result: duplicate_candidate_id = 0 (same location, abbreviated name)\n"
                        + "\n"
                        + "NEW ENTITY: \"Java\" (programming language)\n"
                        + "EXISTING ENTITIES: [{\"candidate_id\": 0, \"name\": \"Java\", \"entity_types\": [\"Location\"], \"summary\": \"An island in Indonesia\"}]\n"
                        + "Result: duplicate_candidate_id = -1 (same name but distinct real-world things)\n"
                        + "\n"
                        + "NEW ENTITY: \"Marco's car\"\n"
                        + "EXISTING ENTITIES: [{\"candidate_id\": 0, \"name\": \"Marco's vehicle\", \"entity_types\": [\"Entity\"], \"summary\": \"Marco drives a red sedan.\"}]\n"
                        + "Result: duplicate_candidate_id = 0 (synonym \u2014 \"car\" and \"vehicle\" refer to the same thing, same possessor)\n"
                        + "</EXAMPLE>\n");
    }

    /**
     * {@code dedupe_nodes.nodes}: resolves several extracted entities against existing ones. Context:
     * {@code previous_episodes}, {@code episode_content}, {@code extracted_nodes}, {@code existing_nodes}.
     */
    public static ChatPrompt nodes(Map<String, Object> context) {
        int count = PythonText.len(get(context, "extracted_nodes"));
        return new ChatPrompt(
                "You are an entity deduplication assistant. NEVER fabricate entity names or mark distinct entities as duplicates.",
                "\n"
                        + "<PREVIOUS MESSAGES>\n"
                        + json(context, "previous_episodes")
                        + "\n"
                        + "</PREVIOUS MESSAGES>\n"
                        + "\n"
                        + "<CURRENT MESSAGE>\n"
                        + str(context, "episode_content")
                        + "\n"
                        + "</CURRENT MESSAGE>\n"
                        + "\n"
                        + "<ENTITIES>\n"
                        + json(context, "extracted_nodes")
                        + "\n"
                        + "</ENTITIES>\n"
                        + "\n"
                        + "<EXISTING ENTITIES>\n"
                        + json(context, "existing_nodes")
                        + "\n"
                        + "</EXISTING ENTITIES>\n"
                        + "\n"
                        + "Each of the above ENTITIES was extracted from the CURRENT MESSAGE.\n"
                        + "For each entity, determine if it is a duplicate of any EXISTING ENTITY.\n"
                        + "Entities should only be considered duplicates if they refer to the *same real-world object or concept*.\n"
                        + "\n"
                        + "NEVER mark entities as duplicates if:\n"
                        + "- They are related but distinct.\n"
                        + "- They have similar names or purposes but refer to separate instances or concepts.\n"
                        + "\n"
                        + "Task:\n"
                        + "ENTITIES contains "
                        + count
                        + " entities with IDs 0 through "
                        + (count - 1)
                        + ".\n"
                        + "Your response MUST include EXACTLY "
                        + count
                        + " resolutions with IDs 0 through "
                        + (count - 1)
                        + ". Do not skip or add IDs.\n"
                        + "\n"
                        + "For every entity, provide:\n"
                        + "- `id`: integer id from ENTITIES\n"
                        + "- `name`: the best full name for the entity (preserve the original name unless a duplicate has a more complete name)\n"
                        + "- `duplicate_candidate_id`: the `candidate_id` of the EXISTING ENTITY that is the best duplicate match, or -1 if there is no duplicate\n"
                        + "\n"
                        + "<EXAMPLE>\n"
                        + "ENTITY: \"Sam\" (Person)\n"
                        + "EXISTING ENTITIES: [{\"candidate_id\": 0, \"name\": \"Sam\", \"entity_types\": [\"Person\"], \"summary\": \"Sam enjoys hiking and photography\"}]\n"
                        + "Result: duplicate_candidate_id = 0 (same person referenced in conversation)\n"
                        + "\n"
                        + "ENTITY: \"NYC\"\n"
                        + "EXISTING ENTITIES: [{\"candidate_id\": 0, \"name\": \"New York City\", \"entity_types\": [\"Location\"]}, {\"candidate_id\": 1, \"name\": \"New York Knicks\", \"entity_types\": [\"Organization\"]}]\n"
                        + "Result: duplicate_candidate_id = 0 (same location, abbreviated name)\n"
                        + "\n"
                        + "ENTITY: \"Java\" (programming language)\n"
                        + "EXISTING ENTITIES: [{\"candidate_id\": 0, \"name\": \"Java\", \"entity_types\": [\"Location\"], \"summary\": \"An island in Indonesia\"}]\n"
                        + "Result: duplicate_candidate_id = -1 (same name but distinct real-world things)\n"
                        + "\n"
                        + "ENTITY: \"Marco's car\"\n"
                        + "EXISTING ENTITIES: [{\"candidate_id\": 0, \"name\": \"Marco's vehicle\", \"entity_types\": [\"Entity\"], \"summary\": \"Marco drives a red sedan.\"}]\n"
                        + "Result: duplicate_candidate_id = 0 (synonym \u2014 \"car\" and \"vehicle\" refer to the same thing, same possessor)\n"
                        + "</EXAMPLE>\n");
    }

    /** {@code dedupe_nodes.node_list}: groups duplicate nodes by UUID. Context: {@code nodes}. */
    public static ChatPrompt nodeList(Map<String, Object> context) {
        return new ChatPrompt(
                "You are an entity deduplication assistant that groups duplicate nodes by UUID.",
                "\n"
                        + "Given the following context, deduplicate a list of nodes:\n"
                        + "\n"
                        + "<NODES>\n"
                        + json(context, "nodes")
                        + "\n"
                        + "</NODES>\n"
                        + "\n"
                        + "Task:\n"
                        + "1. Group nodes together such that all duplicate nodes are in the same list of uuids.\n"
                        + "2. All duplicate uuids should be grouped together in the same list.\n"
                        + "3. Also return a new summary that synthesizes the summaries into a new short summary.\n"
                        + "\n"
                        + "Guidelines:\n"
                        + "1. Each uuid from the list of nodes should appear EXACTLY once in your response.\n"
                        + "2. If a node has no duplicates, it should appear in the response in a list of only one uuid.\n"
                        + "\n"
                        + "<EXAMPLE>\n"
                        + "Input nodes:\n"
                        + "[\n"
                        + "  {\"uuid\": \"a1\", \"name\": \"NYC\", \"summary\": \"New York City\"},\n"
                        + "  {\"uuid\": \"b2\", \"name\": \"New York City\", \"summary\": \"The city of New York\"},\n"
                        + "  {\"uuid\": \"c3\", \"name\": \"Los Angeles\", \"summary\": \"City in California\"}\n"
                        + "]\n"
                        + "\n"
                        + "Result:\n"
                        + "[\n"
                        + "  {\"uuids\": [\"a1\", \"b2\"], \"summary\": \"New York City, also known as NYC\"},\n"
                        + "  {\"uuids\": [\"c3\"], \"summary\": \"City in California\"}\n"
                        + "]\n"
                        + "</EXAMPLE>\n");
    }
}
