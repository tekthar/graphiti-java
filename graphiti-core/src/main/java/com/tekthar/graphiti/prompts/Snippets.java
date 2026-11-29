// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/snippets.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

/** Text shared by several prompts. */
public final class Snippets {
    /**
     * The maximum length of an entity summary, in characters (upstream {@code utils/text_utils.MAX_SUMMARY_CHARS}).
     */
    public static final int MAX_SUMMARY_CHARS = 1000;

    /** {@link #MAX_SUMMARY_CHARS} as text, so prompt text that includes it can be a constant. */
    public static final String MAX_SUMMARY_CHARS_TEXT = "1000";

    /** The summary guidelines included in the summary prompts. */
    public static final String SUMMARY_INSTRUCTIONS = "Guidelines:\n"
            + "        1. Output only factual content. Never explain what you're doing, why, or mention limitations or constraints.\n"
            + "        2. Only use the provided messages, entity, and entity context to set attribute values.\n"
            + "        3. Keep the summary information-dense and entity-specific. STATE FACTS DIRECTLY IN UNDER "
            + Snippets.MAX_SUMMARY_CHARS_TEXT
            + " CHARACTERS.\n"
            + "        4. Preserve all materially relevant names, roles, places, dates, counts, and temporal qualifiers that are explicitly supported.\n"
            + "        5. Prefer compact factual sentences over vague thematic phrasing or meta-language.\n"
            + "        6. When the durable fact is the content of what was said, state the content directly instead of narrating that it was said.\n"
            + "        7. Use communication verbs only when the act of speaking, asking, sharing, presenting, announcing, or telling is itself the important fact.\n"
            + "        8. Never use filler verbs like \"mentioned\", \"described\", \"stated\", \"reported\", \"noted\", \"discussed\", \"referenced\", or \"indicated\" unless the communication act itself is the fact.\n"
            + "        9. Include temporal anchors when the messages provide them and they help ground the fact.\n"
            + "        10. Begin with the entity name or a direct fact, not with \"A\", \"An\", \"The\", or \"This is\" unless that wording is part of the entity name.\n"
            + "\n"
            + "        Example summary:\n"
            + "        BAD: \"The context shows John ordered pizza. Due to length constraints, other details are omitted from this summary.\"\n"
            + "        GOOD: \"John ordered pepperoni pizza from Mario's at 7:30 PM and had it delivered to the office.\"\n"
            + "        ";

    private Snippets() {
    }
}
