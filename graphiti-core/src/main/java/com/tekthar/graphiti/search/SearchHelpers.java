// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/search/search_helpers.py and graphiti_core/prompts/prompt_helpers.py (to_prompt_json)
// (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.search;

import com.tekthar.graphiti.models.CommunityNode;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.models.EntityNode;
import com.tekthar.graphiti.models.EpisodicNode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Formats search results for an LLM, as upstream's {@code search_helpers.py}. */
public final class SearchHelpers {
    private SearchHelpers() {
    }

    /**
     * A fact's validity window, {@code "<valid_at> - <invalid_at>"}, with {@code date unknown} and {@code present} for
     * missing dates. Dates print as Python's {@code str(datetime)}.
     */
    public static String formatEdgeDateRange(EntityEdge edge) {
        Objects.requireNonNull(edge, "edge");
        String validAt = edge.getValidAt() != null ? pythonStr(edge.getValidAt()) : "date unknown";
        String invalidAt = edge.getInvalidAt() != null ? pythonStr(edge.getInvalidAt()) : "present";
        return validAt + " - " + invalidAt;
    }

    /**
     * Turns search results into one context string for an LLM: facts with their validity dates, entities, episodes and
     * communities, each as JSON in tagged sections. The text matches upstream character for character.
     */
    public static String searchResultsToContextString(SearchResults searchResults) {
        Objects.requireNonNull(searchResults, "searchResults");

        List<String[]> factJson = new ArrayList<>();
        for (EntityEdge edge : searchResults.getEdges()) {
            factJson.add(new String[] {
                "fact", edge.getFact(),
                "valid_at", edge.getValidAt() != null ? pythonStr(edge.getValidAt()) : "None",
                "invalid_at", edge.getInvalidAt() != null ? pythonStr(edge.getInvalidAt()) : "Present",
            });
        }
        List<String[]> entityJson = new ArrayList<>();
        for (EntityNode node : searchResults.getNodes()) {
            entityJson.add(new String[] {"entity_name", node.getName(), "summary", node.getSummary()});
        }
        List<String[]> episodeJson = new ArrayList<>();
        for (EpisodicNode episode : searchResults.getEpisodes()) {
            episodeJson.add(new String[] {
                "source_description", episode.getSourceDescription(), "content", episode.getContent(),
            });
        }
        List<String[]> communityJson = new ArrayList<>();
        for (CommunityNode community : searchResults.getCommunities()) {
            communityJson.add(new String[] {"community_name", community.getName(), "summary", community.getSummary()});
        }

        return "\n"
                + "    FACTS and ENTITIES represent relevant context to the current conversation.\n"
                + "    COMMUNITIES represent a cluster of closely related entities.\n"
                + "\n"
                + "    These are the most relevant facts and their valid and invalid dates. Facts are considered valid\n"
                + "    between their valid_at and invalid_at dates. Facts with an invalid_at date of \"Present\" are"
                + " considered valid.\n"
                + "    <FACTS>\n"
                + "            " + toPromptJson(factJson) + "\n"
                + "    </FACTS>\n"
                + "    <ENTITIES>\n"
                + "            " + toPromptJson(entityJson) + "\n"
                + "    </ENTITIES>\n"
                + "    <EPISODES>\n"
                + "            " + toPromptJson(episodeJson) + "\n"
                + "    </EPISODES>\n"
                + "    <COMMUNITIES>\n"
                + "            " + toPromptJson(communityJson) + "\n"
                + "    </COMMUNITIES>\n";
    }

    /** Python's {@code str()} of an aware datetime: {@code 2024-01-02 03:04:05[.ffffff]+00:00}. */
    static String pythonStr(OffsetDateTime value) {
        StringBuilder builder = new StringBuilder(String.format(java.util.Locale.ROOT, "%04d-%02d-%02d %02d:%02d:%02d",
                value.getYear(), value.getMonthValue(), value.getDayOfMonth(), value.getHour(), value.getMinute(),
                value.getSecond()));
        int microseconds = value.getNano() / 1000;
        if (microseconds != 0) {
            builder.append('.').append(String.format(java.util.Locale.ROOT, "%06d", microseconds));
        }
        int offsetSeconds = value.getOffset().getTotalSeconds();
        builder.append(offsetSeconds < 0 ? '-' : '+');
        int absolute = Math.abs(offsetSeconds);
        builder.append(String.format(java.util.Locale.ROOT, "%02d:%02d", absolute / 3600, (absolute / 60) % 60));
        return builder.toString();
    }

    /**
     * Python's {@code json.dumps(data, ensure_ascii=False)} for a list of string-valued objects (each an array of
     * alternating keys and values): separators {@code ", "} and {@code ": "}, non-ASCII kept as is.
     */
    private static String toPromptJson(List<String[]> items) {
        StringBuilder builder = new StringBuilder("[");
        boolean firstItem = true;
        for (String[] item : items) {
            if (!firstItem) {
                builder.append(", ");
            }
            firstItem = false;
            builder.append('{');
            for (int i = 0; i < item.length; i += 2) {
                if (i > 0) {
                    builder.append(", ");
                }
                appendJsonString(builder, item[i]);
                builder.append(": ");
                if (item[i + 1] != null) {
                    appendJsonString(builder, item[i + 1]);
                } else {
                    builder.append("null");
                }
            }
            builder.append('}');
        }
        return builder.append(']').toString();
    }

    private static void appendJsonString(StringBuilder builder, String value) {
        builder.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    builder.append("\\\"");
                    break;
                case '\\':
                    builder.append("\\\\");
                    break;
                case '\n':
                    builder.append("\\n");
                    break;
                case '\r':
                    builder.append("\\r");
                    break;
                case '\t':
                    builder.append("\\t");
                    break;
                case '\b':
                    builder.append("\\b");
                    break;
                case '\f':
                    builder.append("\\f");
                    break;
                default:
                    if (c < 0x20) {
                        builder.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        builder.append(c);
                    }
                    break;
            }
        }
        builder.append('"');
    }
}
