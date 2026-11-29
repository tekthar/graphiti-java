// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Dumps the JDK's character data, one line per code point, for scripts/unicode/gen.py.

import java.io.*;
import java.util.Locale;
public class Dump {
    public static void main(String[] a) throws Exception {
        try (PrintWriter w = new PrintWriter(new BufferedWriter(new FileWriter(a[0])))) {
            for (int cp = 0; cp <= 0x10FFFF; cp++) {
                String s = new String(Character.toChars(cp));
                String lo = s.toLowerCase(Locale.ROOT), up = s.toUpperCase(Locale.ROOT);
                StringBuilder lh = new StringBuilder(); lo.codePoints().forEach(c -> lh.append(Integer.toHexString(c)).append(' '));
                StringBuilder uh = new StringBuilder(); up.codePoints().forEach(c -> uh.append(Integer.toHexString(c)).append(' '));
                w.println(Integer.toHexString(cp) + "\t" + Character.getType(cp) + "\t" + lh.toString().trim() + "\t" + uh.toString().trim()
                    + "\t" + Integer.toHexString(Character.toLowerCase(cp)) + "\t" + Integer.toHexString(Character.toUpperCase(cp))
                    + "\t" + (Character.isWhitespace(cp)?1:0) + (Character.isSpaceChar(cp)?1:0) + (Character.isAlphabetic(cp)?1:0)
                    + (Character.isLetter(cp)?1:0) + (Character.isDigit(cp)?1:0) + (Character.isLetterOrDigit(cp)?1:0)
                    + "\t" + (s.matches("\\p{L}")?1:0) + (s.matches("\\p{N}")?1:0) + (s.matches("(?U)\\w")?1:0) + (s.matches("(?U)\\s")?1:0)
                    + "\t" + (Character.isUpperCase(cp)?1:0) + (Character.isLowerCase(cp)?1:0));
            }
        }
    }
}
