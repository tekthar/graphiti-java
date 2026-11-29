// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/prompts/prompt_helpers.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.prompts;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Helpers shared by the prompts. */
public final class PromptHelpers {
    /** The note appended to every system message so providers keep non-ASCII characters as they are. */
    public static final String DO_NOT_ESCAPE_UNICODE = "\nDo not escape unicode characters.\n";

    private PromptHelpers() {
    }

    /** {@link #toPromptJson(Object, boolean, Integer)} on a single line, keeping non-ASCII characters. */
    public static String toPromptJson(Object data) {
        return toPromptJson(data, false, null);
    }

    /**
     * Serializes data to JSON for use in prompts, producing exactly the text of Python's
     * {@code json.dumps(data, ensure_ascii=ensure_ascii, indent=indent)}.
     *
     * <p>Without an indent the separators are {@code ", "} and {@code ": "}, so {@code {"a": 1, "b": [1, 2]}}. With an
     * indent the item separator is {@code ","} and each item goes on its own line; empty lists and dicts stay
     * {@code []} and {@code {}}. Map keys keep their order. Floats use Python's {@code repr} ({@code 3.0},
     * {@code 1e-05}); NaN and infinities render as {@code NaN}, {@code Infinity} and {@code -Infinity}. Only
     * {@code "}, {@code \} and control characters are escaped, unless {@code ensureAscii} is set, which also escapes
     * every character outside printable ASCII as {@code \}{@code uXXXX} (surrogate pairs as two escapes).
     *
     * <p>Values map to Python values as described on {@link PythonText}. Python's {@code json.dumps} rejects
     * datetimes; upstream passes {@code dt.isoformat()} strings instead, so an {@link OffsetDateTime} here is written
     * as the string {@link PythonText#isoFormat(OffsetDateTime)} returns, which renders the same text. A
     * {@link LocalDate} is written as {@code YYYY-MM-DD} and a {@link UUID} as its lowercase string. Non-string map
     * keys are converted the way Python converts them ({@code 1} to {@code "1"}, {@code True} to {@code "true"},
     * {@code None} to {@code "null"}).
     *
     * @param data the data to serialize
     * @param ensureAscii escape non-ASCII characters; the default keeps them, which is easier to read in LLM logs
     * @param indent spaces per indentation level, or {@code null} for a single line
     * @throws UnsupportedOperationException the data contains a value with no JSON equivalent
     */
    public static String toPromptJson(Object data, boolean ensureAscii, Integer indent) {
        StringBuilder sb = new StringBuilder();
        new PythonJsonWriter(sb, ensureAscii, indent).write(data, 0);
        return sb.toString();
    }

    private static final class PythonJsonWriter {
        private final StringBuilder sb;
        private final boolean ensureAscii;
        private final Integer indent;

        PythonJsonWriter(StringBuilder sb, boolean ensureAscii, Integer indent) {
            this.sb = sb;
            this.ensureAscii = ensureAscii;
            this.indent = indent;
        }

        void write(Object value, int level) {
            value = PythonText.normalize(value);
            if (value == null) {
                sb.append("null");
                return;
            }
            if (value instanceof Boolean) {
                sb.append((Boolean) value ? "true" : "false");
                return;
            }
            if (value instanceof String) {
                writeString((String) value);
                return;
            }
            if (value instanceof Long || value instanceof BigInteger) {
                sb.append(value);
                return;
            }
            if (value instanceof Double) {
                sb.append(floatJson((Double) value));
                return;
            }
            if (value instanceof OffsetDateTime) {
                writeString(PythonText.isoFormat((OffsetDateTime) value));
                return;
            }
            if (value instanceof LocalDateTime) {
                writeString(PythonText.isoFormat((LocalDateTime) value));
                return;
            }
            if (value instanceof LocalDate || value instanceof UUID) {
                writeString(PythonText.str(value));
                return;
            }
            List<Map.Entry<Object, Object>> entries = PythonText.mappingEntries(value);
            if (entries != null) {
                sb.append('{');
                boolean first = true;
                for (Map.Entry<Object, Object> entry : entries) {
                    first = separate(first, level);
                    writeString(keyString(entry.getKey()));
                    sb.append(": ");
                    write(entry.getValue(), level + 1);
                }
                close(first, level, '}');
                return;
            }
            List<Object> items = PythonText.sequenceItems(value);
            if (items != null) {
                sb.append('[');
                boolean first = true;
                for (Object item : items) {
                    first = separate(first, level);
                    write(item, level + 1);
                }
                close(first, level, ']');
                return;
            }
            throw new UnsupportedOperationException(
                    "Object of type " + PythonText.typeName(value) + " is not JSON serializable");
        }

        private boolean separate(boolean first, int level) {
            if (!first) {
                sb.append(indent == null ? ", " : ",");
            }
            if (indent != null) {
                sb.append('\n').append(" ".repeat(Math.max(indent, 0) * (level + 1)));
            }
            return false;
        }

        private void close(boolean empty, int level, char close) {
            if (!empty && indent != null) {
                sb.append('\n').append(" ".repeat(Math.max(indent, 0) * level));
            }
            sb.append(close);
        }

        private static String keyString(Object key) {
            key = PythonText.normalize(key);
            if (key instanceof String) {
                return (String) key;
            }
            if (key == null) {
                return "null";
            }
            if (key instanceof Boolean) {
                return (Boolean) key ? "true" : "false";
            }
            if (key instanceof Double) {
                return floatJson((Double) key);
            }
            if (key instanceof Long || key instanceof BigInteger) {
                return key.toString();
            }
            throw new UnsupportedOperationException(
                    "keys must be str, int, float, bool or None, not " + PythonText.typeName(key));
        }

        private static String floatJson(double d) {
            if (Double.isNaN(d)) {
                return "NaN";
            }
            if (Double.isInfinite(d)) {
                return d > 0 ? "Infinity" : "-Infinity";
            }
            return PythonText.floatRepr(d);
        }

        private void writeString(String s) {
            sb.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"':
                        sb.append("\\\"");
                        break;
                    case '\\':
                        sb.append("\\\\");
                        break;
                    case '\n':
                        sb.append("\\n");
                        break;
                    case '\r':
                        sb.append("\\r");
                        break;
                    case '\t':
                        sb.append("\\t");
                        break;
                    case '\b':
                        sb.append("\\b");
                        break;
                    case '\f':
                        sb.append("\\f");
                        break;
                    default:
                        if (c < ' ' || (ensureAscii && c > '~')) {
                            sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                        break;
                }
            }
            sb.append('"');
        }
    }
}
