// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/dedupe_edges.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import static com.tekthar.graphiti.prompts.PromptContext.str;

import java.util.Map;

/** The {@code dedupe_edges} prompts: fact resolution and invalidation. */
public final class DedupeEdgesPrompts {
    private DedupeEdgesPrompts() {
    }

    /**
     * {@code dedupe_edges.resolve_edge}: finds duplicates and contradictions of a new fact. Context:
     * {@code existing_edges}, {@code edge_invalidation_candidates}, {@code new_edge}.
     */
    public static ChatPrompt resolveEdge(Map<String, Object> context) {
        return new ChatPrompt(
                "You are a fact deduplication assistant. NEVER mark facts as contradicted unless the new fact explicitly makes the old fact false.",
                "\n"
                        + "NEVER mark facts as duplicates if they have key differences, particularly around numeric values, dates, or key qualifiers.\n"
                        + "\n"
                        + "Only mark a fact as contradicted when the NEW FACT and the existing fact cannot both be true.\n"
                        + "Do NOT treat additional activity, progress, status, or project-update facts as contradictions of role,\n"
                        + "ownership, responsibility, membership, or assignment facts. A person doing work on a project is\n"
                        + "compatible with that person remaining responsible for, owning, leading, or being the DRI for the project.\n"
                        + "\n"
                        + "IMPORTANT constraints:\n"
                        + "- duplicate_facts: ONLY idx values from EXISTING FACTS (NEVER include FACT INVALIDATION CANDIDATES)\n"
                        + "- contradicted_facts: idx values from EITHER list (EXISTING FACTS or FACT INVALIDATION CANDIDATES)\n"
                        + "- The idx values are continuous across both lists (INVALIDATION CANDIDATES start where EXISTING FACTS end)\n"
                        + "\n"
                        + "<EXISTING FACTS>\n"
                        + str(context, "existing_edges")
                        + "\n"
                        + "</EXISTING FACTS>\n"
                        + "\n"
                        + "<FACT INVALIDATION CANDIDATES>\n"
                        + str(context, "edge_invalidation_candidates")
                        + "\n"
                        + "</FACT INVALIDATION CANDIDATES>\n"
                        + "\n"
                        + "<NEW FACT>\n"
                        + str(context, "new_edge")
                        + "\n"
                        + "</NEW FACT>\n"
                        + "\n"
                        + "You will receive TWO lists of facts with CONTINUOUS idx numbering across both lists.\n"
                        + "EXISTING FACTS are indexed first, followed by FACT INVALIDATION CANDIDATES.\n"
                        + "\n"
                        + "1. DUPLICATE DETECTION:\n"
                        + "   - If the NEW FACT represents identical factual information as any fact in EXISTING FACTS, return those idx values in duplicate_facts.\n"
                        + "   - If no duplicates, return an empty list for duplicate_facts.\n"
                        + "\n"
                        + "2. CONTRADICTION DETECTION:\n"
                        + "   - Determine which facts the NEW FACT directly contradicts from either list.\n"
                        + "   - A contradiction requires explicit evidence that the old fact stopped being true or was replaced,\n"
                        + "     such as clear termination, replacement, transfer, or mutually exclusive current-state language.\n"
                        + "   - Do NOT infer contradiction from recency alone, episode dates, meeting dates, weekly snapshots,\n"
                        + "     section headings such as \"updates\" or \"status changes\", or a new event involving the same entities.\n"
                        + "   - Do NOT mark a role/ownership/responsibility/assignment fact as contradicted merely because the\n"
                        + "     NEW FACT describes work performed, updates shipped, documents created, progress made, blockers,\n"
                        + "     next steps, or collaboration involving the same person and project.\n"
                        + "   - A fact from EXISTING FACTS can be both a duplicate AND contradicted only when the same assertion\n"
                        + "     is restated with an explicit incompatible change.\n"
                        + "   - Return all contradicted idx values in contradicted_facts.\n"
                        + "   - If no contradictions, return an empty list for contradicted_facts.\n"
                        + "\n"
                        + "<EXAMPLE>\n"
                        + "EXISTING FACT: idx=0, \"Alice joined Acme Corp in 2020\"\n"
                        + "NEW FACT: \"Alice joined Acme Corp in 2020\"\n"
                        + "Result: duplicate_facts=[0], contradicted_facts=[] (identical factual information)\n"
                        + "\n"
                        + "EXISTING FACT: idx=1, \"Alice works at Acme Corp as a software engineer\"\n"
                        + "NEW FACT: \"Alice works at Acme Corp as a senior engineer\"\n"
                        + "Result: duplicate_facts=[], contradicted_facts=[1] (same relationship but updated title \u2014 contradiction, NOT a duplicate)\n"
                        + "\n"
                        + "EXISTING FACT: idx=2, \"Bob ran 5 miles on Tuesday\"\n"
                        + "NEW FACT: \"Bob ran 3 miles on Wednesday\"\n"
                        + "Result: duplicate_facts=[], contradicted_facts=[] (different events on different days \u2014 neither duplicate nor contradiction)\n"
                        + "</EXAMPLE>\n");
    }
}
