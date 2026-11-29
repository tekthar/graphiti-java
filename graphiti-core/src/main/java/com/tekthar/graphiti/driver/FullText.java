// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's src/GraphitiNet.Core/Driver/FullText.cs (no upstream counterpart).

package com.tekthar.graphiti.driver;

import com.tekthar.graphiti.utils.Unicode15;
import java.util.ArrayList;
import java.util.List;

/**
 * The text analysis and BM25 parameters of upstream's full-text search (Neo4j's Lucene indexes with the
 * {@code standard-no-stop-words} analyzer), shared by graphiti-java's drivers so that they find and rank the same
 * terms.
 */
public final class FullText {
    /** BM25 term frequency saturation, Lucene's default. */
    public static final double K1 = 1.2;

    /** BM25 length normalisation, Lucene's default. */
    public static final double B = 0.75;

    private static final int MAX_TERM_LENGTH = 255;

    private FullText() {
    }

    /**
     * Splits text into lower-case terms the way Lucene's {@code StandardTokenizer} (Unicode UAX #29 word boundaries)
     * does for the scripts graphiti-java meets, as Neo4j's {@code standard-no-stop-words} analyzer upstream uses:
     * letters, digits, marks and underscores form words ({@code ADDED_TO_WORKSPACE} is one term); an apostrophe,
     * period or colon between two letters joins them ({@code can't}, {@code u.s.a}); a period, comma or semicolon
     * between two digits joins them ({@code 2026.03}, {@code 1,000}); everything else separates words. Terms are
     * capped at 255 characters, as Lucene.
     *
     * @param text the text; {@code null} or empty gives no terms
     * @return the terms in text order, with repeats
     */
    public static List<String> tokenize(String text) {
        List<String> terms = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return terms;
        }

        int[] runes = text.codePoints().toArray();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < runes.length; i++) {
            int rune = runes[i];
            if (isWordRune(rune)) {
                current.appendCodePoint(Unicode15.toLowerCase(rune));
                continue;
            }

            if (current.length() > 0 && i + 1 < runes.length && joinsAcross(runes[i - 1], rune, runes[i + 1])) {
                current.appendCodePoint(rune);
                continue;
            }

            flush(current, terms);
        }

        flush(current, terms);
        return terms;
    }

    private static void flush(StringBuilder current, List<String> terms) {
        if (current.length() > 0) {
            String term = current.toString();
            terms.add(term.length() > MAX_TERM_LENGTH ? term.substring(0, MAX_TERM_LENGTH) : term);
            current.setLength(0);
        }
    }

    private static boolean isWordRune(int rune) {
        if (Unicode15.isLetterOrDigit(rune)) {
            return true;
        }
        int type = Unicode15.getType(rune);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.CONNECTOR_PUNCTUATION;
    }

    // UAX #29 WB6/WB7 (MidLetter, MidNumLet between letters) and WB11/WB12 (MidNum, MidNumLet between digits).
    private static boolean joinsAcross(int before, int joiner, int after) {
        int c = joiner;
        boolean midLetter = c == '\'' || c == '.' || c == ':' || c == 0x2019 || c == 0x00B7 || c == 0x2027
                || c == 0xFE13 || c == 0xFE55 || c == 0xFF1A;
        boolean midNum = c == '.' || c == ',' || c == ';' || c == '\'' || c == 0x2019 || c == 0x066C || c == 0xFE50
                || c == 0xFE54 || c == 0xFF0C || c == 0xFF1B;
        return (midLetter && Unicode15.isLetter(before) && Unicode15.isLetter(after))
                || (midNum && Unicode15.isDigit(before) && Unicode15.isDigit(after));
    }
}
