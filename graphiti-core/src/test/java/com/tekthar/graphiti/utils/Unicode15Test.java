// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// A graphiti-java addition.

package com.tekthar.graphiti.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tekthar.graphiti.driver.FullText;
import com.tekthar.graphiti.prompts.PythonText;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Unicode 15.0 character data on every JDK; these cases fail on JDK 11 and 17 without the override tables. */
class Unicode15Test {
    // Georgian Mtavruli capital letters (U+1C98 is IN) were added in Unicode 11 (JDK 12).
    private static final String MTAVRULI_IN = new String(Character.toChars(0x1C98));
    private static final String MKHEDRULI_IN = new String(Character.toChars(0x10D8));
    // CJK Unified Ideographs Extension H, added in Unicode 15.
    private static final int CJK_EXT_H = 0x31350;

    @Test
    void lowercasesLettersAddedAfterUnicode10() {
        assertEquals(MKHEDRULI_IN, Unicode15.toLowerCase(MTAVRULI_IN));
        assertEquals("ab" + MKHEDRULI_IN + "cd", Unicode15.toLowerCase("AB" + MTAVRULI_IN + "CD"));
        assertEquals(0x10D8, Unicode15.toLowerCase(0x1C98));
        // U+A7C5 LATIN CAPITAL LETTER S WITH HOOK (Unicode 12) and its lowercase U+0282, which existed before.
        assertEquals(0x0282, Unicode15.toLowerCase(0xA7C5));
        assertEquals(0xA7C5, Unicode15.toUpperCase(0x0282));
        // A dedup case from upstream's recordings: the extracted and existing names are equal once lowercased.
        assertEquals(PythonText.lower("ͩⅽ𞤖შ"), PythonText.lower("ͩⅭ𞤖Შ"));
    }

    @Test
    void keepsTheJdkFullMappingsElsewhere() {
        // Context-sensitive and one-to-many mappings still come from the JDK.
        assertEquals("i̇stanbul", Unicode15.toLowerCase("İstanbul"));
        assertEquals("οδος", Unicode15.toLowerCase("ΟΔΟΣ"));
        assertEquals("ὀδυσσεύς", Unicode15.toLowerCase("ὈΔΥΣΣΕΎΣ"));
        assertEquals("STRASSE", Unicode15.toUpperCase("straße"));
    }

    @Test
    void classifiesCharactersAddedAfterUnicode10() {
        assertEquals(Character.OTHER_LETTER, Unicode15.getType(CJK_EXT_H));
        assertTrue(Unicode15.isLetter(CJK_EXT_H));
        assertTrue(Unicode15.isLetterOrDigit(CJK_EXT_H));
        assertEquals(Character.UPPERCASE_LETTER, Unicode15.getType(0x1C98));
        assertTrue(Unicode15.isUpperCase(0x1C98));
        // Georgian Mkhedruli letters became lowercase letters (Ll) when Mtavruli was added.
        assertEquals(Character.LOWERCASE_LETTER, Unicode15.getType(0x10D8));
        assertTrue(Unicode15.isLowerCase(0x10D8));
        // U+A7C0 LATIN CAPITAL LETTER OLD POLISH O and its lowercase U+A7C1 were added in Unicode 14.
        assertTrue(Unicode15.isUpperCase(0xA7C0));
        assertTrue(Unicode15.isLowerCase(0xA7C1));
        assertTrue(Unicode15.isUpperCase(0x1C90));
        // Unassigned in every version so far.
        assertEquals(Character.UNASSIGNED, Unicode15.getType(0x2FFFF));
        assertFalse(Unicode15.isLetter(0x2FFFF));
    }

    @Test
    void letterOrNumberClassMatchesNewLetters() {
        Pattern word = Pattern.compile("[" + Unicode15.letterOrNumberClass() + "_]+");
        assertTrue(word.matcher(new String(Character.toChars(CJK_EXT_H))).matches());
        assertTrue(word.matcher("abc_123" + MTAVRULI_IN).matches());
        assertFalse(word.matcher("a b").matches());
    }

    @Test
    void tokenizesNewLettersAsWords() {
        String text = "Ⴀ " + MTAVRULI_IN + "ᲐᲑ " + new String(Character.toChars(CJK_EXT_H));
        assertEquals(Arrays.asList("ⴀ", MKHEDRULI_IN + "აბ", new String(Character.toChars(CJK_EXT_H))),
                FullText.tokenize(text));
    }

    @Test
    void reprKeepsNewPrintableCharacters() {
        // Python's repr escapes only non-printable characters; CJK Extension H is printable in Unicode 15.
        String cjk = new String(Character.toChars(CJK_EXT_H));
        assertEquals("'" + cjk + "'", PythonText.repr(cjk));
    }

    /** On JDK 21, whose data is Unicode 15.0, the overrides must agree with the JDK for every code point. */
    @Test
    void agreesWithTheJdkWhereItCarriesUnicode15() {
        Assumptions.assumeTrue(Runtime.version().feature() == 21, "needs a JDK with Unicode 15.0 data (JDK 21)");
        Pattern letterOrNumber = Pattern.compile("[" + Unicode15.letterOrNumberClass() + "]");
        Pattern jdkLetterOrNumber = Pattern.compile("[\\p{L}\\p{N}]");
        for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
            final String at = "U+" + Integer.toHexString(cp);
            assertEquals(Character.getType(cp), Unicode15.getType(cp), at);
            assertEquals(Character.toLowerCase(cp), Unicode15.toLowerCase(cp), at);
            assertEquals(Character.toUpperCase(cp), Unicode15.toUpperCase(cp), at);
            assertEquals(Character.isUpperCase(cp), Unicode15.isUpperCase(cp), at);
            assertEquals(Character.isLowerCase(cp), Unicode15.isLowerCase(cp), at);
            if (Character.isSurrogate((char) cp) && cp <= 0xFFFF) {
                continue;
            }
            String s = new String(Character.toChars(cp));
            assertEquals(s.toLowerCase(Locale.ROOT), Unicode15.toLowerCase(s), at);
            assertEquals(s.toUpperCase(Locale.ROOT), Unicode15.toUpperCase(s), at);
            assertEquals(jdkLetterOrNumber.matcher(s).matches(), letterOrNumber.matcher(s).matches(), at);
        }
    }
}
