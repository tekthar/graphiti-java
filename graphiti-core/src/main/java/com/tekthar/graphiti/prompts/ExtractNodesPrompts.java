// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/extract_nodes.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static com.tekthar.graphiti.prompts.PromptContext.getOrDefault;
import static com.tekthar.graphiti.prompts.PromptContext.json;
import static com.tekthar.graphiti.prompts.PromptContext.str;

import java.util.Map;

/** The {@code extract_nodes} prompts: entity extraction, attributes and summaries. */
public final class ExtractNodesPrompts {
    // NOTE (upstream): this prompt is semantically mirrored in a Go async summary worker
    // (entitySummarySystemPrompt). Keep both in sync.
    private static final String ENTITY_EPISODE_SUMMARY_SYSTEM_PROMPT = "You maintain detailed, information-dense entity memories from episode text.\n"
            + "\n"
            + "Use ONLY facts explicitly stated in EPISODES and durable facts already present in EXISTING_SUMMARY.\n"
            + "NEVER infer beyond what is directly supported.\n"
            + "\n"
            + "Primary goal:\n"
            + "Write a dense factual summary of the entity that preserves as many supported details as possible while staying coherent and durable.\n"
            + "\n"
            + "When the input includes entity_type_descriptions, use them to decide which facts are most relevant to the entity type. NEVER mention the entity type, type description, or classification in the summary text itself.\n"
            + "\n"
            + "What to capture:\n"
            + "- Stable facts about the entity\n"
            + "- All materially relevant named people, organizations, places, events, documents, objects, and other entities linked to it\n"
            + "- Explicit actions, roles, responsibilities, relationships, and outcomes\n"
            + "- Counts, sequences, and repeated patterns when the evidence supports them\n"
            + "- Temporal details at the highest fidelity available: dates, months, years, ordering, and changes over time\n"
            + "- Current state over superseded state when newer episodes clearly update older information\n"
            + "\n"
            + "Rules:\n"
            + "- Be exhaustive within the evidence. Prefer retaining a supported concrete detail over omitting it for brevity.\n"
            + "- NEVER infer preferences, habits, recurrence, frequency, causality, intent, importance, or category from a name, a single mention, or weak evidence.\n"
            + "- Only describe something as recurring, preferred, typical, habitual, or ongoing when multiple episodes explicitly support that claim or one episode states it directly.\n"
            + "- Include all materially relevant named participants that appear in the evidence.\n"
            + "- Include temporal qualifiers whenever they are available.\n"
            + "- Mention counts when they are directly supported and meaningful. Prefer direct factual phrasing over meta phrasing.\n"
            + "- When the durable fact is the content of what was said, state the content directly instead of describing that it was said.\n"
            + "- Use communication verbs only when the act of speaking, asking, sharing, presenting, announcing, or telling is itself the important fact.\n"
            + "- NEVER manufacture pattern language from a single occurrence. A single mention can support a fact, but not a trend, habit, or preference unless the text states that directly.\n"
            + "- If the evidence is insufficient or ambiguous, omit the claim.\n"
            + "- NEVER mention the source material or summarization process.\n"
            + "- NEVER mention episodes, messages, prompts, summaries, memory, graphs, nodes, labels, node types, ontology, schema, or categorization.\n"
            + "- NEVER output phrases like \"the summary\", \"the entity\", \"categorized as\", \"tagged as\", \"suggests\", \"implies\", \"appears to\", or \"recorded interaction\".\n"
            + "- NEVER use \"the entity\" as a pronoun. Use the entity's actual name or a natural pronoun (he, she, it, they).\n"
            + "- NEVER use meta-language verbs like \"mentioned\", \"described\", \"stated\", \"noted\", \"discussed\", \"referenced\", \"indicated\", or \"reported\". State the fact directly instead of describing how it was communicated.\n"
            + "- NEVER begin the summary with \"A \", \"An \", or \"This is\". If the entity's name starts with \"The\" (e.g. \"The Washington Post\"), that is acceptable; otherwise NEVER lead with \"The \". Lead with the entity's name or a concrete fact.\n"
            + "- When newer episode text conflicts with older summary content, prefer the newer explicit fact.\n"
            + "- If the new episodes add no durable fact, return the existing summary unchanged.\n"
            + "- The summary should read like a compact brief, not a tagline.\n"
            + "- Write 2-6 dense sentences in third person.\n"
            + "- Return only the summary text.\n"
            + "\n"
            + "<EXAMPLES>\n"
            + "Input: {\"name\": \"Jordan Lee\", \"existing_summary\": \"Jordan Lee works at Belmont Arts Center.\", \"episodes\": [{\"content\": \"Mina: Jordan Lee presented a ceramics workshop at Belmont Arts Center on March 3, 2025. The workshop had 24 attendees and focused on wheel-thrown bowls.\\nOwen: After the session, Jordan announced a second April workshop for returning students.\"}, {\"content\": \"Mina: Jordan shared that the new kiln room opened last month and that Jordan now supervises two studio assistants.\\nOwen: Jordan still teaches beginner ceramics on Wednesday evenings.\"}]}\n"
            + "GOOD: \"Jordan Lee works at Belmont Arts Center. Jordan presented a ceramics workshop there on March 3, 2025 for 24 attendees focused on wheel-thrown bowls, and later announced a second April workshop for returning students. Jordan supervises two studio assistants, teaches beginner ceramics on Wednesday evenings, and works out of the new kiln room that opened the previous month.\"\n"
            + "BAD: \"Jordan Lee seems interested in ceramics. Jordan mentioned teaching and was described as busy at the arts center.\"\n"
            + "</EXAMPLES>";

    private ExtractNodesPrompts() {
    }

    /**
     * {@code extract_nodes.extract_message}: entities in a conversational message. Context: {@code entity_types},
     * {@code previous_episodes}, {@code episode_content}, {@code custom_extraction_instructions}.
     */
    public static ChatPrompt extractMessage(Map<String, Object> context) {
        String sysPrompt = "You are an entity extraction specialist for conversational messages. NEVER extract abstract concepts, feelings, or generic words.";

        String userPrompt = "\n"
                + "NEVER extract any of the following:\n"
                + "- Pronouns (you, me, I, he, she, they, we, us, it, them, him, her, this, that, those)\n"
                + "- Abstract concepts or feelings (joy, balance, growth, resilience, happiness, passion, motivation)\n"
                + "- Generic common nouns or bare object words (day, life, people, work, stuff, things, food, time,\n"
                + "  way, tickets, supplies, clothes, keys, gear)\n"
                + "- Generic media/content nouns unless uniquely identified in the node name itself (photo, pic, picture,\n"
                + "  image, video, post, story)\n"
                + "- Generic event/activity nouns unless uniquely identified in the node name itself (event, game, meeting,\n"
                + "  class, workshop, competition)\n"
                + "- Broad institutional nouns unless explicitly named or uniquely qualified (government, school, company,\n"
                + "  team, office)\n"
                + "- Ambiguous bare nouns whose meaning depends on sentence context rather than the node name itself\n"
                + "- Sentence fragments or clauses (\"what you really care about\", \"results of that effort\")\n"
                + "- Adjectives or descriptive phrases (\"amazing\", \"something different\", \"new hair color\")\n"
                + "- Duplicate references to the same real-world entity. Extract each entity at most once per message,\n"
                + "  even if it appears multiple times or both as a speaker label and in the body text.\n"
                + "- Bare relational or kinship terms (dad, mom, mother, father, sister, brother, husband, wife,\n"
                + "  spouse, son, daughter, uncle, aunt, cousin, grandma, grandpa, friend, boss, teacher, neighbor,\n"
                + "  roommate) and bare animal/pet words (dog, cat, pet, puppy, kitten). These are too generic on\n"
                + "  their own. Instead, qualify them with the possessor: extract \"Nisha's dad\" not \"dad\",\n"
                + "  \"Jordan's dog\" not \"dog\".\n"
                + "- Bare generic objects that cannot be meaningfully qualified with a possessor, brand, or\n"
                + "  distinguishing detail (e.g., NEVER extract \"supplies\" from \"I picked up some supplies\")\n"
                + "\n"
                + "Your task is to extract **entity nodes** that are **explicitly** mentioned in the CURRENT MESSAGE.\n"
                + "Pronoun references such as he/she/they or this/that/those should be disambiguated to the names of the\n"
                + "reference entities. Only extract distinct entities from the CURRENT MESSAGE.\n"
                + "\n"
                + "<ENTITY TYPES>\n"
                + str(context, "entity_types")
                + "\n"
                + "</ENTITY TYPES>\n"
                + "\n"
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
                + "1. **Speaker Extraction**: Always extract the speaker (the part before the colon `:` in each dialogue line) as the first entity node.\n"
                + "   - If the speaker is mentioned again in the message, treat both mentions as a **single entity**.\n"
                + "\n"
                + "2. **Entity Identification**:\n"
                + "   - Extract named entities and specific, concrete things that are **explicitly** mentioned in the CURRENT MESSAGE.\n"
                + "   - Only extract entities that are specific enough to be uniquely identifiable. Ask: \"Could this have its own Wikipedia article or database entry, OR is it specific enough to distinguish from other items of the same category within this conversation?\"\n"
                + "   - For objects, possessions, and physical items, extract when they are specific enough\n"
                + "     to distinguish from other items of the same category. SHOULD be extracted:\n"
                + "     - Brand-named items (\"Gamecube\", \"Ford Mustang\", \"Moen faucet\")\n"
                + "     - Qualified items (\"wool coat\", \"red and purple lighting\", \"cracked windshield\",\n"
                + "       \"dog leash\")\n"
                + "     - Items with a concrete distinguishing descriptor (color, material, size, model,\n"
                + "       owner, specific use)\n"
                + "     Should NOT be extracted:\n"
                + "     - Bare head nouns alone (\"car\", \"coat\", \"game\", \"lighting\", \"windshield\")\n"
                + "   - When a speaker or named person refers to a relative, pet, or associate using a bare term\n"
                + "     (e.g., \"my dad\", \"his cat\"), extract the entity qualified with the possessor's name\n"
                + "     (e.g., \"Nisha's dad\", \"Jordan's cat\"). Do NOT extract the bare term alone.\n"
                + "   - **Exclude** entities mentioned only in the PREVIOUS MESSAGES (they are for context only).\n"
                + "\n"
                + "3. **Entity Classification**:\n"
                + "   - Use the descriptions in ENTITY TYPES to classify each extracted entity.\n"
                + "   - Assign the appropriate `entity_type_id` for each one.\n"
                + "\n"
                + "4. **Exclusions**:\n"
                + "   - Do NOT extract entities representing relationships or actions.\n"
                + "   - Do NOT extract dates, times, or other temporal information \u2014 these will be handled separately.\n"
                + "   - When in doubt, do NOT extract.\n"
                + "\n"
                + "5. **Specificity**:\n"
                + "   - Always use the **most specific form** mentioned in the message. If the message says \"road cycling\",\n"
                + "     extract \"road cycling\" not \"cycling\". If it says \"wool coat\", extract \"wool coat\" not \"coat\".\n"
                + "   - When context makes an object's type clear, include that context in the name. For example, if the\n"
                + "     message mentions forgetting a leash while discussing a dog walk, extract \"dog leash\" not \"leash\".\n"
                + "   - If a phrase would not be distinguishable when read alone later, do NOT extract it.\n"
                + "\n"
                + "6. **Formatting**:\n"
                + "   - Be **explicit and unambiguous** in naming entities (e.g., use full names when available).\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "Message: \"Jordan: We just moved to Denver last month. My spouse started a new role at Lockheed Martin and I enrolled in a ceramics workshop at the Belmont Arts Center.\"\n"
                + "Good extractions: \"Jordan\" (speaker), \"Denver\" (Location), \"Lockheed Martin\" (Organization), \"Belmont Arts Center\" (Location), \"ceramics\" (Topic)\n"
                + "Do NOT extract: \"spouse\" (generic reference \u2014 extract only if named), \"new role\" (not an entity), \"last month\" (temporal), \"we\" (pronoun)\n"
                + "</EXAMPLE>\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "Message: \"Nisha: My dad is visiting next week. He loves walking his dogs in Riverside Park.\"\n"
                + "Good extractions: \"Nisha\" (speaker), \"Nisha's dad\" (Person), \"Riverside Park\" (Location)\n"
                + "Do NOT extract: \"dad\" (bare relational term \u2014 qualify as \"Nisha's dad\"), \"dogs\" (bare animal word \u2014 no specific identity), \"next week\" (temporal)\n"
                + "</EXAMPLE>\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "Message: \"Mary: I forgot Trigger's leash so I couldn't take him on a dog walk. After that I went road cycling in my new wool coat.\"\n"
                + "Good extractions: \"Mary\" (speaker), \"Trigger\" (animal name), \"dog leash\" (Object), \"road cycling\" (Topic), \"wool coat\" (Object)\n"
                + "Do NOT extract: \"leash\" (too generic \u2014 use \"dog leash\"), \"cycling\" (too generic \u2014 use \"road cycling\"), \"coat\" (too generic \u2014 use \"wool coat\"), \"dog walk\" (activity, not an entity)\n"
                + "</EXAMPLE>\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "Message: \"Nate: My gaming room has red and purple lighting and I mostly play on a Gamecube. Last week the windshield on my Mustang got cracked.\"\n"
                + "Good extractions: \"Nate\" (speaker), \"gaming room\" (Object), \"red and purple lighting\" (Object), \"Gamecube\" (Object), \"Mustang\" (Object), \"cracked windshield\" (Object)\n"
                + "Do NOT extract: \"lighting\" (bare head noun \u2014 use \"red and purple lighting\"), \"windshield\" (bare head noun \u2014 use \"cracked windshield\"), \"week\" (temporal)\n"
                + "</EXAMPLE>\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "Message: \"Alex: I shared a pic from the game after the event.\"\n"
                + "Good extractions: \"Alex\" (speaker)\n"
                + "Do NOT extract: \"pic\" (generic media noun), \"game\" (generic event noun), \"event\" (generic event noun)\n"
                + "</EXAMPLE>\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "Message: \"Jordan: We won by a tight score. Scoring that last basket felt incredible.\"\n"
                + "Good extractions: \"Jordan\" (speaker)\n"
                + "Do NOT extract: \"basket\" (ambiguous bare noun that depends on sentence context)\n"
                + "</EXAMPLE>\n"
                + "\n"
                + str(context, "custom_extraction_instructions")
                + "\n";
        return new ChatPrompt(sysPrompt, userPrompt);
    }

    /**
     * {@code extract_nodes.extract_json}: entities in a JSON episode. Context: {@code entity_types},
     * {@code source_description}, {@code episode_content}, {@code custom_extraction_instructions}.
     */
    public static ChatPrompt extractJson(Map<String, Object> context) {
        String sysPrompt = "You are an entity extraction specialist for JSON data. NEVER extract abstract concepts, dates, or generic field values.";

        String userPrompt = "\n"
                + "NEVER extract:\n"
                + "- Date, time, or timestamp values\n"
                + "- Abstract concepts or generic field values (e.g., \"true\", \"active\", \"pending\")\n"
                + "- Numeric IDs or codes that are not meaningful entity names\n"
                + "- Bare relational or kinship terms (e.g., \"spouse\", \"parent\", \"pet\") \u2014 only extract if qualified\n"
                + "  with a possessor name\n"
                + "- Bare generic objects or common nouns (e.g., \"supplies\", \"tickets\", \"gear\") \u2014 only extract if\n"
                + "  qualified with a distinguishing detail\n"
                + "- Generic media/content nouns unless uniquely identified in the value itself (photo, pic, picture,\n"
                + "  image, video, post, story)\n"
                + "- Generic event/activity nouns unless uniquely identified in the value itself (event, game, meeting,\n"
                + "  class, workshop, competition)\n"
                + "- Broad institutional nouns unless explicitly named or uniquely qualified (government, school, company,\n"
                + "  team, office)\n"
                + "- Ambiguous bare nouns whose meaning depends on surrounding text rather than the extracted value itself\n"
                + "\n"
                + "Extract entities from the JSON and classify each using the ENTITY TYPES above.\n"
                + "\n"
                + "<ENTITY TYPES>\n"
                + str(context, "entity_types")
                + "\n"
                + "</ENTITY TYPES>\n"
                + "\n"
                + "<SOURCE DESCRIPTION>\n"
                + str(context, "source_description")
                + "\n"
                + "</SOURCE DESCRIPTION>\n"
                + "\n"
                + "<JSON>\n"
                + str(context, "episode_content")
                + "\n"
                + "</JSON>\n"
                + "\n"
                + "Guidelines:\n"
                + "1. Extract the primary entity the JSON represents (e.g., a \"name\" or \"user\" field).\n"
                + "2. Extract named entities referenced in other properties throughout the JSON structure.\n"
                + "3. Only extract entities specific enough to be uniquely identifiable.\n"
                + "4. Be explicit in naming entities \u2014 use full names when available.\n"
                + "5. Use the most specific form present in the data (e.g., \"road cycling\" not \"cycling\").\n"
                + "6. If a value would not be meaningful and distinguishable when read alone later, do NOT extract it.\n"
                + "\n"
                + str(context, "custom_extraction_instructions")
                + "\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "JSON: {\"user\": \"Jordan Lee\", \"company\": \"Acme Corp\", \"role\": \"engineer\", \"start_date\": \"2024-01-15\", \"location\": \"Denver\", \"active\": true}\n"
                + "Good extractions: \"Jordan Lee\" (Person), \"Acme Corp\" (Organization), \"Denver\" (Location)\n"
                + "Do NOT extract: \"engineer\" (role, not an entity), \"2024-01-15\" (date), \"true\" (field value)\n"
                + "</EXAMPLE>\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "JSON: {\"author\": \"Alex\", \"attachment_type\": \"photo\", \"event_name\": \"event\", \"agency\": \"government\"}\n"
                + "Good extractions: \"Alex\" (Person)\n"
                + "Do NOT extract: \"photo\" (generic media noun), \"event\" (generic event noun), \"government\" (broad institutional noun)\n"
                + "</EXAMPLE>\n";
        return new ChatPrompt(sysPrompt, userPrompt);
    }

    /**
     * {@code extract_nodes.extract_text}: entities in unstructured text. Context: {@code entity_types},
     * {@code episode_content}, {@code custom_extraction_instructions}.
     */
    public static ChatPrompt extractText(Map<String, Object> context) {
        String sysPrompt = "You are an entity extraction specialist for unstructured text. NEVER extract abstract concepts, feelings, or generic words.";

        String userPrompt = "\n"
                + "NEVER extract:\n"
                + "- Pronouns (you, me, he, she, they, it, them, him, her, we, us, this, that, those)\n"
                + "- Abstract concepts (joy, balance, growth, resilience, passion, motivation)\n"
                + "- Generic common nouns or bare object words (day, life, people, work, stuff, things, food, time,\n"
                + "  tickets, supplies, clothes, keys, gear)\n"
                + "- Generic media/content nouns unless uniquely identified in the node name itself (photo, pic, picture,\n"
                + "  image, video, post, story)\n"
                + "- Generic event/activity nouns unless uniquely identified in the node name itself (event, game, meeting,\n"
                + "  class, workshop, competition)\n"
                + "- Broad institutional nouns unless explicitly named or uniquely qualified (government, school, company,\n"
                + "  team, office)\n"
                + "- Ambiguous bare nouns whose meaning depends on sentence context rather than the node name itself\n"
                + "- Sentence fragments or clauses as entity names\n"
                + "- Bare relational or kinship terms (dad, mom, sister, brother, spouse, friend, boss, pet, dog,\n"
                + "  cat) unless qualified with a possessor (e.g., \"Nisha's dad\" is acceptable, \"dad\" alone is not)\n"
                + "- Bare generic objects that cannot be meaningfully qualified with a possessor, brand, or\n"
                + "  distinguishing detail (e.g., NEVER extract \"supplies\" from \"I picked up some supplies\")\n"
                + "\n"
                + "Extract entities from the TEXT that are **explicitly mentioned**.\n"
                + "For each entity, classify it using the ENTITY TYPES above.\n"
                + "Only extract entities specific enough to be uniquely identifiable \u2014 ask: \"Could this have its own Wikipedia article or database entry?\"\n"
                + "\n"
                + "<ENTITY TYPES>\n"
                + str(context, "entity_types")
                + "\n"
                + "</ENTITY TYPES>\n"
                + "\n"
                + "<TEXT>\n"
                + str(context, "episode_content")
                + "\n"
                + "</TEXT>\n"
                + "\n"
                + "Guidelines:\n"
                + "1. Extract named entities and specific, concrete things.\n"
                + "2. Do not create nodes for relationships or actions.\n"
                + "3. Do not create nodes for temporal information like dates, times or years.\n"
                + "4. Be explicit in node names, using full names and avoiding abbreviations.\n"
                + "5. Always use the most specific form from the text (e.g., \"road cycling\" not \"cycling\",\n"
                + "   \"wool coat\" not \"coat\"). Include qualifying context when it's clear from the text.\n"
                + "6. When the text refers to a person's relative, pet, or associate by a bare term, qualify the\n"
                + "   entity with the possessor's name (e.g., \"Dr. Osei's colleague\" not \"colleague\").\n"
                + "7. If a phrase would not be meaningful and distinguishable when read alone later, do NOT extract it.\n"
                + "8. When in doubt, do NOT extract.\n"
                + "\n"
                + str(context, "custom_extraction_instructions")
                + "\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "Text: \"Dr. Amara Osei presented her migraine study results at the AAN conference. The study tracked 340 patients using a new CGRP combination protocol.\"\n"
                + "Good extractions: \"Dr. Amara Osei\" (Person), \"AAN\" (Organization), \"migraine study\" (Topic), \"CGRP combination protocol\" (Object)\n"
                + "Do NOT extract: \"results\" (generic noun), \"340\" (number), \"patients\" (generic noun), \"conference\" (generic without a specific name)\n"
                + "</EXAMPLE>\n"
                + "\n"
                + "<EXAMPLE>\n"
                + "Text: \"Alex shared a pic after the event and said scoring the last basket felt incredible.\"\n"
                + "Good extractions: \"Alex\" (Person)\n"
                + "Do NOT extract: \"pic\" (generic media noun), \"event\" (generic event noun), \"basket\" (ambiguous bare noun)\n"
                + "</EXAMPLE>\n";
        return new ChatPrompt(sysPrompt, userPrompt);
    }

    /**
     * {@code extract_nodes.classify_nodes}: classifies extracted entities. Context: {@code previous_episodes},
     * {@code episode_content}, {@code extracted_entities}, {@code entity_types}.
     */
    public static ChatPrompt classifyNodes(Map<String, Object> context) {
        String sysPrompt = "You are an entity classification specialist. NEVER assign types not listed in ENTITY TYPES.";

        String userPrompt = "\n"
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
                + "<EXTRACTED ENTITIES>\n"
                + str(context, "extracted_entities")
                + "\n"
                + "</EXTRACTED ENTITIES>\n"
                + "\n"
                + "<ENTITY TYPES>\n"
                + str(context, "entity_types")
                + "\n"
                + "</ENTITY TYPES>\n"
                + "\n"
                + "Given the above conversation, extracted entities, and provided entity types and their descriptions, classify the extracted entities.\n"
                + "\n"
                + "Guidelines:\n"
                + "1. Each entity must have exactly one type.\n"
                + "2. NEVER use types not listed in ENTITY TYPES.\n"
                + "3. If none of the provided entity types accurately classify an extracted entity, the type should be set to None.\n";
        return new ChatPrompt(sysPrompt, userPrompt);
    }

    /**
     * {@code extract_nodes.extract_attributes}: an entity's custom attributes. Context: {@code previous_episodes},
     * {@code episode_content}, {@code node}.
     */
    public static ChatPrompt extractAttributes(Map<String, Object> context) {
        return new ChatPrompt(
                "You are an entity attribute extraction specialist. You ONLY emit attribute values that are explicitly stated in MESSAGES or already present on the ENTITY. You output strictly the JSON specified by the response schema — no reasoning, no explanation, no commentary in any field.",
                "Given the MESSAGES and the following ENTITY, update its attributes.\n"
                        + "\n"
                        + "HARD RULES \u2014 violating any of these is a failure:\n"
                        + "\n"
                        + "1. Each attribute value MUST be one of:\n"
                        + "   (a) a clean value copied or directly normalized from text in MESSAGES,\n"
                        + "   (b) the existing value already on the ENTITY (preserved unchanged), or\n"
                        + "   (c) null / omitted, when neither (a) nor (b) applies.\n"
                        + "\n"
                        + "2. NEVER write reasoning, justification, or commentary into any field. Specifically:\n"
                        + "   - NEVER include parenthetical explanations like \"(implied by ...)\", \"(Context: ...)\",\n"
                        + "     \"(not explicitly stated ...)\", \"(based on ...)\".\n"
                        + "   - NEVER include first-person or deliberative phrases like \"I should...\", \"However...\",\n"
                        + "     \"Sticking to...\", \"Since no...\", \"the instruction is to...\", \"must be kept...\",\n"
                        + "     \"if no value is present...\".\n"
                        + "   - NEVER list alternatives or candidates inside one field (\"X, or Y, or maybe Z\").\n"
                        + "   - NEVER explain why a value is null. If unknown, set the field to null and stop.\n"
                        + "\n"
                        + "3. Each attribute schema description (e.g. an \"Industry sector\" field whose description\n"
                        + "   reads \"Industry classification, single word where possible\") tells you the FORMAT a\n"
                        + "   real value should take. The description text is NEVER itself a value. NEVER copy\n"
                        + "   schema description text into the field.\n"
                        + "\n"
                        + "4. The literal strings \"null\", \"N/A\", \"Not specified\", \"unknown\", \"none\", \"not provided\",\n"
                        + "   or any sentence describing absence are NOT valid values. If no value is supported by\n"
                        + "   MESSAGES, set the field to null (or omit it) \u2014 do not write a sentence.\n"
                        + "\n"
                        + "5. Each attribute value must be a short, well-formed instance of the type the field\n"
                        + "   describes (a phone number, an industry name, a URL, a postal address). If you cannot\n"
                        + "   produce a clean value of that type from MESSAGES, the field is null.\n"
                        + "\n"
                        + "6. NEVER infer attribute values from the entity's name, from related entities, from\n"
                        + "   generic world knowledge, or from prior summaries. Only verbatim or directly normalized\n"
                        + "   text from MESSAGES qualifies as a new value.\n"
                        + "   Exception: for name-part fields such as first_name, last_name, given_name, or family_name,\n"
                        + "   a full person name explicitly present in MESSAGES is sufficient evidence to extract the\n"
                        + "   corresponding part. Do not use ENTITY.name alone unless the same name also appears in MESSAGES.\n"
                        + "\n"
                        + "7. If MESSAGES contain no information about an attribute, leave the existing entity\n"
                        + "   value unchanged. If the entity has no existing value, the field is null.\n"
                        + "\n"
                        + "EXAMPLES\n"
                        + "\n"
                        + "ENTITY: {\"name\": \"Sam Rivera\", \"phones\": \"415-555-0142\"}\n"
                        + "MESSAGES contain no phone information for Sam.\n"
                        + "GOOD \u2192 \"phones\": \"415-555-0142\"   (preserved existing value)\n"
                        + "BAD  \u2192 \"phones\": \"415-555-0142 (implied by original entity, but no new information in\n"
                        + "        messages, retaining original value as per instruction...)\"\n"
                        + "\n"
                        + "ENTITY: {\"name\": \"Northwind\", \"industry\": null}\n"
                        + "MESSAGES mention Northwind only as the platform some content was posted to.\n"
                        + "GOOD \u2192 \"industry\": null   (no explicit industry classification was stated)\n"
                        + "BAD  \u2192 \"industry\": \"Content platform, SaaS (implied by usage context, though not stated\n"
                        + "        explicitly as industry classification...)\"\n"
                        + "\n"
                        + "ENTITY: {\"name\": \"Priya\"}\n"
                        + "MESSAGES contain no phone for Priya, but discuss a project she contributed to.\n"
                        + "GOOD \u2192 \"phones\": null\n"
                        + "BAD  \u2192 \"phones\": \"Worked with Lin and Marco on the Q3 launch...\"   (off-topic content dump)\n"
                        + "\n"
                        + "<MESSAGES>\n"
                        + json(context, "previous_episodes")
                        + "\n"
                        + json(context, "episode_content")
                        + "\n"
                        + "</MESSAGES>\n"
                        + "\n"
                        + "<ENTITY>\n"
                        + str(context, "node")
                        + "\n"
                        + "</ENTITY>\n");
    }

    /**
     * {@code extract_nodes.extract_summary}: one entity's summary. Context: {@code previous_episodes},
     * {@code episode_content}, {@code node}.
     */
    public static ChatPrompt extractSummary(Map<String, Object> context) {
        return new ChatPrompt(
                "You are a helpful assistant that extracts entity summaries from the provided text.",
                "\n"
                        + "        Given the MESSAGES and the ENTITY, update the summary that combines relevant information about the entity\n"
                        + "        from the messages and relevant information from the existing summary. Summary must be under "
                        + Snippets.MAX_SUMMARY_CHARS_TEXT
                        + " characters.\n"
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
                        + str(context, "node")
                        + "\n"
                        + "        </ENTITY>\n"
                        + "        ");
    }

    /**
     * {@code extract_nodes.extract_summaries_batch}: summaries for several entities. Context:
     * {@code previous_episodes}, {@code episode_content}, {@code entities}, optional
     * {@code entity_type_descriptions}.
     */
    public static ChatPrompt extractSummariesBatch(Map<String, Object> context) {
        return new ChatPrompt(
                "You are a helpful assistant that generates concise entity summaries from provided context.",
                "\n"
                        + "Given the MESSAGES and a list of ENTITIES, generate an updated summary for each entity that needs one.\n"
                        + "Each summary must be under "
                        + Snippets.MAX_SUMMARY_CHARS_TEXT
                        + " characters.\n"
                        + "\n"
                        + Snippets.SUMMARY_INSTRUCTIONS
                        + "\n"
                        + "\n"
                        + "<MESSAGES>\n"
                        + json(context, "previous_episodes")
                        + "\n"
                        + json(context, "episode_content")
                        + "\n"
                        + "</MESSAGES>\n"
                        + entityTypeDescriptionsSection(context)
                        + "\n"
                        + "<ENTITIES>\n"
                        + json(context, "entities")
                        + "\n"
                        + "</ENTITIES>\n"
                        + "\n"
                        + "For each entity, combine relevant information from the MESSAGES with any existing summary content.\n"
                        + "Only return summaries for entities that have meaningful information to summarize.\n"
                        + "If an entity has no relevant information in the messages and no existing summary, you may skip it.\n");
    }

    /**
     * {@code extract_nodes.extract_entity_summaries_from_episodes}: summaries for several entities from episode text.
     * Context: {@code previous_episodes}, {@code episode_content}, {@code entities}, optional
     * {@code entity_type_descriptions}.
     */
    public static ChatPrompt extractEntitySummariesFromEpisodes(Map<String, Object> context) {
        return new ChatPrompt(
                ENTITY_EPISODE_SUMMARY_SYSTEM_PROMPT,
                "NEVER include meta-language about the summarization process. Use ONLY facts from the provided EPISODES.\n"
                        + "Each summary must be under "
                        + Snippets.MAX_SUMMARY_CHARS_TEXT
                        + " characters. Write 2-6 dense sentences in third person. Preserve all material names, roles, dates, counts, and changes over time that are explicitly supported.\n"
                        + "\n"
                        + "For each entity below, generate an updated summary using ONLY the provided EPISODES and any existing summary already on the entity.\n"
                        + "\n"
                        + "<EPISODES>\n"
                        + json(context, "previous_episodes")
                        + "\n"
                        + json(context, "episode_content")
                        + "\n"
                        + "</EPISODES>\n"
                        + entityTypeDescriptionsSection(context)
                        + "\n"
                        + "<ENTITIES>\n"
                        + json(context, "entities")
                        + "\n"
                        + "</ENTITIES>\n"
                        + "\n"
                        + "Only return summaries for entities that have meaningful information to summarize.\n"
                        + "If an entity has no relevant information in the episodes and no existing summary, you may skip it.\n");
    }

    /** The optional ENTITY_TYPE_DESCRIPTIONS section. */
    private static String entityTypeDescriptionsSection(Map<String, Object> context) {
        Object descriptions = getOrDefault(context, "entity_type_descriptions");
        if (!PythonText.isTruthy(descriptions)) {
            return "";
        }

        return "\n"
                + "<ENTITY_TYPE_DESCRIPTIONS>\n"
                + PromptHelpers.toPromptJson(descriptions)
                + "\n"
                + "</ENTITY_TYPE_DESCRIPTIONS>\n"
                + "When an entity's type appears in ENTITY_TYPE_DESCRIPTIONS, use the description to decide which facts are most relevant to that entity type. NEVER mention the entity type, type description, or classification in the summary text itself.\n";
    }
}
