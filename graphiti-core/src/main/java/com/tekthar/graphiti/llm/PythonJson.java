// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Llm/PythonJson.cs (a graphiti-net addition).

package com.tekthar.graphiti.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.tekthar.graphiti.prompts.PythonText;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes JSON the way Python's {@code json.dumps} does with default settings: {@code ", "} and {@code ": "}
 * separators and non-ASCII characters escaped. Upstream puts {@code json.dumps} output into prompts, cache keys and
 * episode chunks, so matching it keeps them identical.
 */
public final class PythonJson {
    private PythonJson() {
    }

    /** {@code json.dumps(node)}. */
    public static String dumps(JsonNode node) {
        return dumps(node, false);
    }

    /** {@code json.dumps(node, sort_keys=sortKeys)}. */
    public static String dumps(JsonNode node, boolean sortKeys) {
        StringBuilder sb = new StringBuilder();
        write(sb, node, sortKeys);
        return sb.toString();
    }

    private static void write(StringBuilder sb, JsonNode node, boolean sortKeys) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            sb.append("null");
        } else if (node.isObject()) {
            sb.append('{');
            List<Map.Entry<String, JsonNode>> props = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                props.add(fields.next());
            }
            if (sortKeys) {
                props.sort(Map.Entry.comparingByKey(PythonText.CODE_POINT_ORDER));
            }
            boolean first = true;
            for (Map.Entry<String, JsonNode> prop : props) {
                if (!first) {
                    sb.append(", ");
                }
                first = false;
                writeString(sb, prop.getKey());
                sb.append(": ");
                write(sb, prop.getValue(), sortKeys);
            }
            sb.append('}');
        } else if (node.isArray()) {
            sb.append('[');
            for (int i = 0; i < node.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                write(sb, node.get(i), sortKeys);
            }
            sb.append(']');
        } else if (node.isTextual()) {
            writeString(sb, node.textValue());
        } else if (node.isBoolean()) {
            sb.append(node.booleanValue() ? "true" : "false");
        } else if (node.isIntegralNumber()) {
            sb.append(node.bigIntegerValue());
        } else if (node.isNumber()) {
            double d = node.doubleValue();
            if (Double.isNaN(d)) {
                sb.append("NaN");
            } else if (Double.isInfinite(d)) {
                sb.append(d > 0 ? "Infinity" : "-Infinity");
            } else {
                sb.append(PythonText.floatRepr(d));
            }
        } else {
            sb.append(node.toString());
        }
    }

    /** Writes a JSON string literal with Python's default escaping ({@code ensure_ascii=True}). */
    public static void writeString(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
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
                    if (c < 0x20 || c >= 0x7f) {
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
