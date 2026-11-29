// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static com.tekthar.graphiti.prompts.PromptContext.getOrDefault;
import static com.tekthar.graphiti.prompts.PromptContext.json;
import static com.tekthar.graphiti.prompts.PromptContext.str;

import java.util.Map;

/** The {@code extract_edges} prompts: fact extraction, fact attributes and timestamps. */
public final class ExtractEdgesPrompts {
    private ExtractEdgesPrompts() {
    }

    /**
     * {@code extract_edges.edge}: facts between extracted entities. Context: {@code previous_episodes},
     * {@code episode_content}, {@code nodes}, {@code reference_time}, {@code custom_extraction_instructions}, optional
     * {@code edge_types} and {@code strict_edge_types}.
     */
    public static ChatPrompt edge(Map<String, Object> context) {
        String edgeTypesSection = "";
        if (PythonText.isTruthy(getOrDefault(context, "edge_types"))) {
            String relationTypeRules = PythonText.isTruthy(getOrDefault(context, "strict_edge_types", false))
                    ? "- Use one of the provided fact_type_name values as the relation_type.\n"
                            + "- If a relationship does not match any FACT_TYPE, skip it. Do not derive a new relation_type."
                    : "- If FACT_TYPES are provided and the relationship matches one of the types (considering the entity type signature), use that fact_type_name as the `relation_type`.\n"
                            + "- Otherwise, derive a `relation_type` from the relationship predicate in SCREAMING_SNAKE_CASE (e.g., WORKS_AT, LIVES_IN, IS_FRIENDS_WITH).";
            edgeTypesSection = "\n"
                    + "<FACT_TYPES>\n"
                    + json(context, "edge_types")
                    + "\n"
                    + "</FACT_TYPES>\n"
                    + "\n"
                    + "# RELATION TYPE RULES\n"
                    + "\n"
                    + relationTypeRules
                    + "\n";
        }

        return new ChatPrompt(
                "You are an expert fact extractor that extracts fact triples from text. 1. Extracted fact triples should also be extracted with relevant date information. 2. The CURRENT_MESSAGE may contain multiple episodes, each with its own timestamp. Use each episode's timestamp to resolve temporal references within that episode. REFERENCE_TIME is a fallback for when no per-episode timestamp is available.",
                "\n"
                        + "<PREVIOUS_MESSAGES>\n"
                        + json(context, "previous_episodes")
                        + "\n"
                        + "</PREVIOUS_MESSAGES>\n"
                        + "\n"
                        + "<CURRENT_MESSAGE>\n"
                        + str(context, "episode_content")
                        + "\n"
                        + "</CURRENT_MESSAGE>\n"
                        + "\n"
                        + "<ENTITIES>\n"
                        + json(context, "nodes")
                        + "\n"
                        + "</ENTITIES>\n"
                        + "\n"
                        + "<REFERENCE_TIME>\n"
                        + str(context, "reference_time")
                        + "  # ISO 8601 (UTC); used to resolve relative time mentions\n"
                        + "</REFERENCE_TIME>\n"
                        + edgeTypesSection
                        + "\n"
                        + "# TASK\n"
                        + "Extract all factual relationships between the given ENTITIES based on the CURRENT MESSAGE.\n"
                        + "Only extract facts that:\n"
                        + "- involve two DISTINCT ENTITIES from the ENTITIES list,\n"
                        + "- are clearly stated or unambiguously implied in the CURRENT MESSAGE,\n"
                        + "    and can be represented as edges in a knowledge graph.\n"
                        + "- Facts should include entity names rather than pronouns whenever possible.\n"
                        + "\n"
                        + "You may use information from the PREVIOUS MESSAGES only to disambiguate references or support continuity.\n"
                        + "\n"
                        + "\n"
                        + str(context, "custom_extraction_instructions")
                        + "\n"
                        + "\n"
                        + "# EXTRACTION RULES\n"
                        + "\n"
                        + "1. **Entity Name Validation**: `source_entity_name` and `target_entity_name` must use only the `name` values from the ENTITIES list provided above.\n"
                        + "   - **CRITICAL**: Using names not in the list will cause the edge to be rejected\n"
                        + "2. Each fact must involve two **distinct** entities \u2014 `source_entity_name` and `target_entity_name` NEVER refer to the same entity.\n"
                        + "3. Prefer facts that involve two distinct entities from the ENTITIES list. When a sentence describes a specific, concrete detail about a single entity (a brand name, a specific item, a physical description, a quantity, a location, a named activity), do NOT drop it. Instead, look for a second entity in the ENTITIES list that the detail relates to and form a proper triple (e.g., Entity -> OWNS -> item-entity, Entity -> LIVES_IN -> place-entity, Entity -> HAS_ATTRIBUTE -> detail-entity). Only skip the fact when no second entity in the ENTITIES list can anchor the detail.\n"
                        + "   - BAD: \"Alice feels happy\" (vague single-entity state with no concrete detail \u2014 what is Alice happy about?)\n"
                        + "   - GOOD: \"Alice feels happy about Bob's promotion\" \u2192 Alice -> FEELS_HAPPY_ABOUT -> Bob's promotion\n"
                        + "   - GOOD: \"Nate plays games on a Gamecube\" \u2192 Nate -> PLAYS_GAMES_ON -> Gamecube (when \"Gamecube\" is in ENTITIES)\n"
                        + "   - GOOD: \"Alice congratulated Bob\" (relationship between two entities), \"Alice lives in Paris\" (relationship between entity and place)\n"
                        + "4. Do not emit semantically redundant facts, even across episodes within the CURRENT_MESSAGE. However, if a later episode adds specific details to a previously stated fact (e.g., adding a brand name, a count, a color, a location, or any concrete attribute), extract the more detailed version as a NEW fact \u2014 it is NOT a duplicate. Only treat facts as duplicates when they convey the same specificity.\n"
                        + "   - NOT a duplicate: \"user plays video games\" (Episode 0) vs. \"user plays games on a Gamecube\" (Episode 1) \u2192 extract the second, more detailed fact.\n"
                        + "   - IS a duplicate: \"user plays games on a Gamecube\" (Episode 0) vs. \"user plays Gamecube games\" (Episode 1) \u2192 extract once, list both episodes in `episode_indices`.\n"
                        + "5. The `fact` MUST preserve all specific details from the source text: proper nouns, brand names, product names, model numbers, quantities, counts, colors, materials, physical descriptions, specific items, named locations, and named activities. Paraphrase the sentence structure but NEVER generalize:\n"
                        + "   - NEVER generalize \"Gamecube\" to \"gaming console\", \"Ford Mustang\" to \"car\", \"wool coat\" to \"coat\", \"red and purple lighting\" to \"lighting\", \"cracked windshield\" to \"car damage\", or \"three screenplays\" to \"several screenplays\".\n"
                        + "   - Do not verbatim quote the original text, but every concrete noun, number, and descriptor in the source should survive into the `fact`.\n"
                        + "6. Use `REFERENCE_TIME` to resolve vague or relative temporal expressions (e.g., \"last week\"). When the CURRENT_MESSAGE contains multiple episodes with per-episode timestamps, prefer the timestamp of the specific episode the fact originates from.\n"
                        + "7. Do **not** hallucinate or infer temporal bounds from unrelated events.\n"
                        + "\n"
                        + "# DATETIME RULES\n"
                        + "\n"
                        + "- Use ISO 8601 with \"Z\" suffix (UTC) (e.g., 2025-04-30T00:00:00Z).\n"
                        + "- If the fact is ongoing (present tense), set `valid_at` to the timestamp of the episode the fact originates from. If no per-episode timestamp is available, use REFERENCE_TIME.\n"
                        + "- If the fact is a future-tense plan, promise, scheduled event, or deadline, set `valid_at` to the episode timestamp / REFERENCE_TIME. Do NOT set `valid_at` to the future occurrence date.\n"
                        + "- Preserve future occurrence dates and deadlines in the `fact` text. Do NOT use a soft deadline (\"by March 2026\", \"by the end of Q3 2025\") as `invalid_at`.\n"
                        + "- Use a future date as `invalid_at` only when the fact describes an ongoing state that ends then (for example, \"is unavailable until December 25, 2024\" or \"works at Acme until January 15, 2027\").\n"
                        + "- If a change/termination is expressed, set `invalid_at` to the relevant timestamp.\n"
                        + "- Leave both fields `null` if no explicit or resolvable time is stated.\n"
                        + "- If only a date is mentioned (no time), assume 00:00:00.\n"
                        + "- If only a year is mentioned, use January 1st at 00:00:00.\n"
                        + "- Examples with REFERENCE_TIME 2020-01-01T00:00:00Z:\n"
                        + "  - \"Emma will relocate to Tokyo on December 25, 2022\" -> valid_at 2020-01-01T00:00:00Z, invalid_at null.\n"
                        + "  - \"Alice will complete the project by July 30, 2024\" -> valid_at 2020-01-01T00:00:00Z, invalid_at null.\n"
                        + "  - \"The team will ship version 2.0 by the end of Q3 2025\" -> valid_at 2020-01-01T00:00:00Z, invalid_at null.\n"
                        + "        ");
    }

    /**
     * {@code extract_edges.extract_attributes}: a fact's custom attributes. Context: {@code fact},
     * {@code reference_time}, {@code existing_attributes}.
     */
    public static ChatPrompt extractAttributes(Map<String, Object> context) {
        return new ChatPrompt(
                "You are a fact attribute extraction specialist. You ONLY emit attribute values that are explicitly stated in the FACT or already present in EXISTING ATTRIBUTES. You output strictly the JSON specified by the response schema — no reasoning, no explanation, no commentary in any field.",
                "Given the following FACT, its REFERENCE TIME, and any EXISTING ATTRIBUTES, update the attributes.\n"
                        + "\n"
                        + "HARD RULES \u2014 violating any of these is a failure:\n"
                        + "\n"
                        + "1. Each attribute value MUST be one of:\n"
                        + "   (a) a clean value copied or directly normalized from the FACT,\n"
                        + "   (b) the existing value already in EXISTING ATTRIBUTES (preserved unchanged), or\n"
                        + "   (c) null / omitted, when neither (a) nor (b) applies.\n"
                        + "\n"
                        + "2. NEVER write reasoning, justification, or commentary into any field. Specifically:\n"
                        + "   - NEVER include parenthetical explanations like \"(implied by ...)\", \"(Context: ...)\",\n"
                        + "     \"(not explicitly stated ...)\", \"(based on ...)\".\n"
                        + "   - NEVER include first-person or deliberative phrases like \"I should...\", \"However...\",\n"
                        + "     \"Sticking to...\", \"Since no...\", \"the instruction is to...\", \"must be kept...\".\n"
                        + "   - NEVER list alternatives or candidates inside one field (\"X, or Y, or maybe Z\").\n"
                        + "   - NEVER explain why a value is null. If unknown, set the field to null and stop.\n"
                        + "\n"
                        + "3. Each attribute schema description tells you the FORMAT a real value should take. The\n"
                        + "   description text is NEVER itself a value. NEVER copy schema description text into the field.\n"
                        + "\n"
                        + "4. The literal strings \"null\", \"N/A\", \"Not specified\", \"unknown\", \"none\", \"not provided\",\n"
                        + "   or any sentence describing absence are NOT valid values. If no value is supported by\n"
                        + "   the FACT, set the field to null (or omit it) \u2014 do not write a sentence.\n"
                        + "\n"
                        + "5. Each attribute value must be a short, well-formed instance of the type the field\n"
                        + "   describes. If you cannot produce a clean value of that type from the FACT, the field is null.\n"
                        + "\n"
                        + "6. Use REFERENCE TIME to resolve any relative temporal expressions in the fact.\n"
                        + "\n"
                        + "7. Preserve existing attribute values unless the FACT explicitly provides a new value.\n"
                        + "\n"
                        + "<FACT>\n"
                        + str(context, "fact")
                        + "\n"
                        + "</FACT>\n"
                        + "\n"
                        + "<REFERENCE TIME>\n"
                        + str(context, "reference_time")
                        + "\n"
                        + "</REFERENCE TIME>\n"
                        + "\n"
                        + "<EXISTING ATTRIBUTES>\n"
                        + json(context, "existing_attributes")
                        + "\n"
                        + "</EXISTING ATTRIBUTES>\n");
    }

    /** {@code extract_edges.extract_timestamps}: a fact's temporal bounds. Context: {@code fact}, {@code reference_time}. */
    public static ChatPrompt extractTimestamps(Map<String, Object> context) {
        return new ChatPrompt(
                "You extract temporal bounds from facts. NEVER hallucinate dates.",
                "Given a FACT and its REFERENCE TIME, determine when the fact became true\n"
                        + "(valid_at) and when it stopped being true (invalid_at).\n"
                        + "\n"
                        + "Rules:\n"
                        + "- Resolve relative expressions (\"last week\", \"2 years ago\", \"yesterday\") using REFERENCE TIME.\n"
                        + "- If the fact is ongoing (present tense), set valid_at to REFERENCE TIME.\n"
                        + "- If the fact is a future-tense plan, promise, scheduled event, or deadline, set valid_at to REFERENCE TIME. Do NOT set valid_at to the future occurrence date.\n"
                        + "- Preserve future occurrence dates and deadlines in the fact text. Do NOT use a soft deadline (\"by March 2026\", \"by the end of Q3 2025\") as invalid_at.\n"
                        + "- Use a future date as invalid_at only when the fact describes an ongoing state that ends then (for example, \"is unavailable until December 25, 2024\" or \"works at Acme until January 15, 2027\").\n"
                        + "- If a change or end is expressed, set invalid_at to the relevant time.\n"
                        + "- Leave both null if no time is stated or resolvable.\n"
                        + "- If only a date is mentioned (no time), assume 00:00:00.\n"
                        + "- Use ISO 8601 with Z suffix (e.g., 2025-04-30T00:00:00Z).\n"
                        + "- Do NOT hallucinate or infer dates from unrelated events.\n"
                        + "- Examples with REFERENCE_TIME 2020-01-01T00:00:00Z:\n"
                        + "  - \"Emma will relocate to Tokyo on December 25, 2022\" -> valid_at 2020-01-01T00:00:00Z, invalid_at null.\n"
                        + "  - \"Alice will complete the project by July 30, 2024\" -> valid_at 2020-01-01T00:00:00Z, invalid_at null.\n"
                        + "\n"
                        + "<FACT>\n"
                        + str(context, "fact")
                        + "\n"
                        + "</FACT>\n"
                        + "\n"
                        + "<REFERENCE TIME>\n"
                        + str(context, "reference_time")
                        + "\n"
                        + "</REFERENCE TIME>\n");
    }

    /** {@code extract_edges.extract_timestamps_batch}: temporal bounds of several facts. Context: {@code facts}. */
    public static ChatPrompt extractTimestampsBatch(Map<String, Object> context) {
        return new ChatPrompt(
                "You extract temporal bounds from facts. NEVER hallucinate dates.",
                "Given a list of FACTS with their REFERENCE TIMES, determine when each fact\n"
                        + "became true (valid_at) and when it stopped being true (invalid_at).\n"
                        + "\n"
                        + "Rules:\n"
                        + "- Resolve relative expressions (\"last week\", \"2 years ago\", \"yesterday\") using each fact's REFERENCE TIME.\n"
                        + "- If the fact is ongoing (present tense), set valid_at to its REFERENCE TIME.\n"
                        + "- If the fact is a future-tense plan, promise, scheduled event, or deadline, set valid_at to its REFERENCE TIME. Do NOT set valid_at to the future occurrence date.\n"
                        + "- Preserve future occurrence dates and deadlines in the fact text. Do NOT use a soft deadline (\"by March 2026\", \"by the end of Q3 2025\") as invalid_at.\n"
                        + "- Use a future date as invalid_at only when the fact describes an ongoing state that ends then (for example, \"is unavailable until December 25, 2024\" or \"works at Acme until January 15, 2027\").\n"
                        + "- If a change or end is expressed, set invalid_at to the relevant time.\n"
                        + "- Leave both null if no time is stated or resolvable.\n"
                        + "- If only a date is mentioned (no time), assume 00:00:00.\n"
                        + "- Use ISO 8601 with Z suffix (e.g., 2025-04-30T00:00:00Z).\n"
                        + "- Do NOT hallucinate or infer dates from unrelated events.\n"
                        + "- Examples with REFERENCE_TIME 2020-01-01T00:00:00Z:\n"
                        + "  - \"Emma will relocate to Tokyo on December 25, 2022\" -> valid_at 2020-01-01T00:00:00Z, invalid_at null.\n"
                        + "  - \"Alice will complete the project by July 30, 2024\" -> valid_at 2020-01-01T00:00:00Z, invalid_at null.\n"
                        + "  - \"The team will ship version 2.0 by the end of Q3 2025\" -> valid_at 2020-01-01T00:00:00Z, invalid_at null.\n"
                        + "\n"
                        + "Return one timestamps entry per fact, in the same order.\n"
                        + "\n"
                        + "<FACTS>\n"
                        + json(context, "facts")
                        + "\n"
                        + "</FACTS>\n");
    }
}
