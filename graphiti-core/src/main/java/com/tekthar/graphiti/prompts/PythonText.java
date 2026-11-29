// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Prompts/PythonText.cs (a graphiti-net addition).

package com.tekthar.graphiti.prompts;

import com.tekthar.graphiti.utils.Unicode15;
import com.fasterxml.jackson.databind.JsonNode;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Renders Java values the way Python renders the equivalent Python values, so prompt text built from a context
 * matches upstream byte for byte.
 *
 * <p>Upstream prompts are f-strings. A field such as {@code {context['entity_types']}} renders with Python's
 * {@code str()}, which for a list or dict is its {@code repr()} ({@code [{'name': 'Alice', 'active': True}]}), not
 * JSON. {@link #str} and {@link #repr} reproduce that.
 *
 * <p>Values map to Python values like this: {@code null} is {@code None}; {@link Boolean} is {@code bool};
 * {@link Byte}, {@link Short}, {@link Integer}, {@link Long} and {@link BigInteger} are {@code int}; {@link Float},
 * {@link Double} and {@link BigDecimal} are {@code float} (converted to {@code double}); {@link String} and
 * {@link Character} are {@code str}; {@link Map}s (in iteration order) are {@code dict}; other {@link Iterable}s and
 * arrays are {@code list}; {@link OffsetDateTime}, {@link ZonedDateTime} and {@link Instant} are aware
 * {@code datetime}s; {@link LocalDateTime} is a naive {@code datetime}; {@link LocalDate} is {@code date};
 * {@link UUID} is {@code uuid.UUID}; Jackson {@link JsonNode}s are what {@code json.loads} would return for them (an
 * integral number is an {@code int}, any other number a {@code float}). Other types are not supported and throw
 * {@link UnsupportedOperationException}.
 *
 * <p>Datetimes: build contexts the way upstream does. Where upstream passes {@code dt.isoformat()} (episode timestamps
 * in {@code previous_episodes}, {@code extract_edges.extract_timestamps}'s {@code reference_time}), pass the string
 * {@link #isoFormat(OffsetDateTime)} returns. Where upstream passes the {@code datetime} itself
 * ({@code extract_edges.edge} and {@code extract_edges.extract_attributes}'s {@code reference_time}), pass the
 * {@link OffsetDateTime}: it renders as {@code str(datetime)}, {@code 2025-01-03 09:30:15+00:00}.
 *
 * <p>Map order matters: Python dicts keep insertion order. Use {@link java.util.LinkedHashMap}.
 */
public final class PythonText {
    /**
     * The characters Python's {@code str.isspace()}, {@code str.split()}, {@code str.strip()} and the {@code \s} of a
     * {@code str} regex treat as whitespace.
     */
    public static final String WHITESPACE = "\t\n\u000b\f\r\u001c\u001d\u001e\u001f \u0085\u00a0\u1680\u2000\u2001"
            + "\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u2028\u2029\u202f\u205f\u3000";

    /**
     * A regex character class body matching Python's {@code \s} on {@code str}; use it as {@code "[" + WHITESPACE_CLASS
     * + "]"}. Java's own {@code \s} is ASCII-only.
     */
    public static final String WHITESPACE_CLASS =
            "\\t\\n\\x0B\\f\\r\\x1C-\\x1F \\x85\\xA0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000";

    /**
     * Python's string order: by code point. {@link String#compareTo} compares UTF-16 code units, which puts characters
     * outside the Basic Multilingual Plane (emoji) before U+E000 to U+FFFF; Python puts them after.
     */
    public static final Comparator<String> CODE_POINT_ORDER = PythonText::compareCodePoints;

    private PythonText() {
    }

    /** Python's {@code str(value)}: what an f-string field {@code {value}} renders. */
    public static String str(Object value) {
        value = normalize(value);
        if (value instanceof String) {
            return (String) value;
        }
        if (value instanceof OffsetDateTime) {
            return isoFormat((OffsetDateTime) value, ' ');
        }
        if (value instanceof LocalDateTime) {
            return isoFormat((LocalDateTime) value, null, ' ');
        }
        if (value instanceof LocalDate) {
            return value.toString();
        }
        if (value instanceof UUID) {
            return value.toString();
        }
        return repr(value);
    }

    /** Python's {@code repr(value)}. */
    public static String repr(Object value) {
        StringBuilder sb = new StringBuilder();
        appendRepr(sb, value);
        return sb.toString();
    }

    /**
     * Python's {@code datetime.isoformat()} for an aware datetime: {@code 2025-01-03T09:30:15.123456+00:00}, with the
     * fraction only when the microseconds are not zero. Python datetimes have microsecond resolution, so nanoseconds
     * below a microsecond are dropped.
     */
    public static String isoFormat(OffsetDateTime value) {
        return isoFormat(value, 'T');
    }

    /** Python's {@code datetime.isoformat()} for a naive datetime: no UTC offset. */
    public static String isoFormat(LocalDateTime value) {
        return isoFormat(value, null, 'T');
    }

    /**
     * Python's {@code repr(float)}, which {@code str()} and {@code json.dumps} also use: the shortest text that
     * round-trips, in fixed notation with at least one decimal ({@code 3.0}, {@code 0.0001}) unless the exponent is
     * below -4 or above 15 ({@code 1e-05}, {@code 1e+16}). Infinities and NaN render as {@code inf}, {@code -inf} and
     * {@code nan}.
     */
    public static String floatRepr(double value) {
        if (Double.isNaN(value)) {
            return "nan";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "inf" : "-inf";
        }
        if (value == 0) {
            return 1 / value < 0 ? "-0.0" : "0.0";
        }
        BigDecimal exact = new BigDecimal(Math.abs(value));
        BigDecimal shortest = exact;
        for (int precision = 1; precision <= 17; precision++) {
            BigDecimal rounded = exact.round(new MathContext(precision, RoundingMode.HALF_EVEN));
            if (rounded.doubleValue() == Math.abs(value)) {
                shortest = rounded;
                break;
            }
        }
        shortest = shortest.stripTrailingZeros();
        String digits = shortest.unscaledValue().toString();
        // value = 0.<digits> * 10^decimalPoint
        int decimalPoint = digits.length() - shortest.scale();
        StringBuilder sb = new StringBuilder();
        if (value < 0) {
            sb.append('-');
        }
        if (decimalPoint > -4 && decimalPoint <= 16) {
            if (decimalPoint <= 0) {
                sb.append("0.").append("0".repeat(-decimalPoint)).append(digits);
            } else if (decimalPoint >= digits.length()) {
                sb.append(digits).append("0".repeat(decimalPoint - digits.length())).append(".0");
            } else {
                sb.append(digits, 0, decimalPoint).append('.').append(digits, decimalPoint, digits.length());
            }
        } else {
            sb.append(digits.charAt(0));
            if (digits.length() > 1) {
                sb.append('.').append(digits, 1, digits.length());
            }
            int exp = decimalPoint - 1;
            sb.append('e').append(exp < 0 ? '-' : '+');
            int abs = Math.abs(exp);
            if (abs < 10) {
                sb.append('0');
            }
            sb.append(abs);
        }
        return sb.toString();
    }

    /**
     * Python truthiness: {@code None}, {@code False}, zero, and empty strings, lists and dicts are false; everything
     * else is true. Upstream prompts use it for optional sections ({@code if context.get('edge_types'):}).
     */
    public static boolean isTruthy(Object value) {
        value = normalize(value);
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof String) {
            return !((String) value).isEmpty();
        }
        if (value instanceof Double) {
            return (Double) value != 0;
        }
        if (value instanceof Long) {
            return (Long) value != 0;
        }
        if (value instanceof BigInteger) {
            return ((BigInteger) value).signum() != 0;
        }
        List<Map.Entry<Object, Object>> entries = mappingEntries(value);
        if (entries != null) {
            return !entries.isEmpty();
        }
        List<Object> items = sequenceItems(value);
        if (items != null) {
            return !items.isEmpty();
        }
        return true;
    }

    /**
     * Python's {@code len(value)} for a string, list or dict.
     *
     * @throws UnsupportedOperationException the value has no length
     */
    public static int len(Object value) {
        value = normalize(value);
        if (value == null) {
            throw new UnsupportedOperationException("object of type 'NoneType' has no len()");
        }
        if (value instanceof String) {
            String s = (String) value;
            return s.codePointCount(0, s.length());
        }
        List<Map.Entry<Object, Object>> entries = mappingEntries(value);
        if (entries != null) {
            return entries.size();
        }
        List<Object> items = sequenceItems(value);
        if (items != null) {
            return items.size();
        }
        throw new UnsupportedOperationException("object of type '" + typeName(value) + "' has no len()");
    }

    /**
     * Reduces a value to the small set of types the formatters handle: JSON scalars become their Java equivalents,
     * numbers become {@link Long}, {@link BigInteger} or {@link Double}, {@link Character} becomes {@link String}, and
     * {@link ZonedDateTime} and {@link Instant} become {@link OffsetDateTime}. Containers are left as they are.
     */
    public static Object normalize(Object value) {
        if (value == null || value instanceof String || value instanceof Boolean || value instanceof Long
                || value instanceof Double || value instanceof BigInteger) {
            return value;
        }
        if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).longValue();
        }
        if (value instanceof Float || value instanceof BigDecimal) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof Character) {
            return value.toString();
        }
        if (value instanceof ZonedDateTime) {
            return ((ZonedDateTime) value).toOffsetDateTime();
        }
        if (value instanceof Instant) {
            return OffsetDateTime.ofInstant((Instant) value, ZoneOffset.UTC);
        }
        if (value instanceof JsonNode) {
            JsonNode node = (JsonNode) value;
            if (node.isNull() || node.isMissingNode()) {
                return null;
            }
            if (node.isTextual()) {
                return node.textValue();
            }
            if (node.isBoolean()) {
                return node.booleanValue();
            }
            if (node.isIntegralNumber()) {
                return node.canConvertToLong() ? (Object) node.longValue() : node.bigIntegerValue();
            }
            if (node.isNumber()) {
                return node.doubleValue();
            }
            return node;
        }
        return value;
    }

    /** A dict-like value's entries, in order, or {@code null} if the value is not dict-like. */
    public static List<Map.Entry<Object, Object>> mappingEntries(Object value) {
        if (value instanceof JsonNode) {
            JsonNode node = (JsonNode) value;
            if (!node.isObject()) {
                return null;
            }
            List<Map.Entry<Object, Object>> entries = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                entries.add(new AbstractMap.SimpleImmutableEntry<>(field.getKey(), field.getValue()));
            }
            return entries;
        }
        if (value instanceof Map) {
            List<Map.Entry<Object, Object>> entries = new ArrayList<>();
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
                entries.add(new AbstractMap.SimpleImmutableEntry<>(entry.getKey(), entry.getValue()));
            }
            return entries;
        }
        return null;
    }

    /** A list-like value's items, or {@code null} if the value is not list-like. */
    public static List<Object> sequenceItems(Object value) {
        if (value instanceof JsonNode) {
            JsonNode node = (JsonNode) value;
            if (!node.isArray()) {
                return null;
            }
            List<Object> items = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                items.add(item);
            }
            return items;
        }
        if (value instanceof Collection) {
            return new ArrayList<>((Collection<?>) value);
        }
        if (value instanceof Iterable) {
            List<Object> items = new ArrayList<>();
            for (Object item : (Iterable<?>) value) {
                items.add(item);
            }
            return items;
        }
        if (value != null && value.getClass().isArray()) {
            int n = Array.getLength(value);
            List<Object> items = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                items.add(Array.get(value, i));
            }
            return items;
        }
        return null;
    }

    /** The name of a value's type, as error messages show it ({@code NoneType} for {@code null}). */
    public static String typeName(Object value) {
        return value == null ? "NoneType" : value.getClass().getSimpleName();
    }

    /** Python's {@code str.isspace()} for one character. */
    public static boolean isSpace(char c) {
        return WHITESPACE.indexOf(c) >= 0;
    }

    /** Python's {@code str.strip()}. */
    public static String strip(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isSpace(text.charAt(start))) {
            start++;
        }
        while (end > start && isSpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    /** Python's {@code str.rstrip()}. */
    public static String rstrip(String text) {
        int end = text.length();
        while (end > 0 && isSpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    /** Python's {@code str.split()} with no separator: runs of whitespace split, and empty parts are dropped. */
    public static List<String> split(String text) {
        List<String> parts = new ArrayList<>();
        int i = 0;
        int n = text.length();
        while (i < n) {
            while (i < n && isSpace(text.charAt(i))) {
                i++;
            }
            int start = i;
            while (i < n && !isSpace(text.charAt(i))) {
                i++;
            }
            if (i > start) {
                parts.add(text.substring(start, i));
            }
        }
        return parts;
    }

    /** Python's {@code len(str)}: the number of code points (a surrogate pair counts once). */
    public static int codePointLength(String text) {
        return text.codePointCount(0, text.length());
    }

    /**
     * Python's {@code text[:stop]}: the first {@code stop} code points, or for a negative {@code stop} all but the
     * last {@code -stop}.
     */
    public static String sliceTo(String text, int stop) {
        int length = codePointLength(text);
        stop = stop < 0 ? Math.max(0, length + stop) : Math.min(stop, length);
        return text.substring(0, text.offsetByCodePoints(0, stop));
    }

    /**
     * Python's {@code str.lower()}: Unicode full lowercase mapping, including U+0130 to {@code i} plus a combining dot
     * and capital sigma at the end of a word to final sigma, which {@link String#toLowerCase(Locale)} with
     * {@link Locale#ROOT} also does.
     */
    public static String lower(String text) {
        return Unicode15.toLowerCase(text);
    }

    private static int compareCodePoints(String x, String y) {
        if (x == null || y == null) {
            return x == null ? (y == null ? 0 : -1) : 1;
        }
        int i = 0;
        int j = 0;
        while (i < x.length() && j < y.length()) {
            int a = x.codePointAt(i);
            int b = y.codePointAt(j);
            if (a != b) {
                return Integer.compare(a, b);
            }
            i += Character.charCount(a);
            j += Character.charCount(b);
        }
        return Integer.compare(x.length() - i, y.length() - j);
    }

    private static void appendRepr(StringBuilder sb, Object value) {
        value = normalize(value);
        if (value == null) {
            sb.append("None");
            return;
        }
        if (value instanceof Boolean) {
            sb.append((Boolean) value ? "True" : "False");
            return;
        }
        if (value instanceof String) {
            appendStringRepr(sb, (String) value);
            return;
        }
        if (value instanceof Long || value instanceof BigInteger) {
            sb.append(value);
            return;
        }
        if (value instanceof Double) {
            sb.append(floatRepr((Double) value));
            return;
        }
        if (value instanceof OffsetDateTime) {
            OffsetDateTime dto = (OffsetDateTime) value;
            appendDateTimeRepr(sb, dto.toLocalDateTime(), dto.getOffset());
            return;
        }
        if (value instanceof LocalDateTime) {
            appendDateTimeRepr(sb, (LocalDateTime) value, null);
            return;
        }
        if (value instanceof LocalDate) {
            LocalDate date = (LocalDate) value;
            sb.append("datetime.date(").append(date.getYear()).append(", ").append(date.getMonthValue()).append(", ")
                    .append(date.getDayOfMonth()).append(')');
            return;
        }
        if (value instanceof UUID) {
            sb.append("UUID('").append(value).append("')");
            return;
        }
        List<Map.Entry<Object, Object>> entries = mappingEntries(value);
        if (entries != null) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<Object, Object> entry : entries) {
                if (!first) {
                    sb.append(", ");
                }
                first = false;
                appendRepr(sb, entry.getKey());
                sb.append(": ");
                appendRepr(sb, entry.getValue());
            }
            sb.append('}');
            return;
        }
        List<Object> items = sequenceItems(value);
        if (items != null) {
            sb.append('[');
            boolean first = true;
            for (Object item : items) {
                if (!first) {
                    sb.append(", ");
                }
                first = false;
                appendRepr(sb, item);
            }
            sb.append(']');
            return;
        }
        throw new UnsupportedOperationException("Values of type '" + typeName(value) + "' have no Python equivalent; "
                + "pass strings, numbers, booleans, null, dates, lists or maps.");
    }

    /** CPython's {@code unicode_repr}. */
    private static void appendStringRepr(StringBuilder sb, String s) {
        char quote = s.indexOf('\'') >= 0 && s.indexOf('"') < 0 ? '"' : '\'';
        sb.append(quote);
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int units = Character.charCount(cp);
            if (cp == quote || cp == '\\') {
                sb.append('\\').append((char) cp);
            } else if (cp == '\t') {
                sb.append("\\t");
            } else if (cp == '\n') {
                sb.append("\\n");
            } else if (cp == '\r') {
                sb.append("\\r");
            } else if (cp < ' ' || cp == 0x7F) {
                sb.append(String.format(Locale.ROOT, "\\x%02x", cp));
            } else if (cp < 0x7F || isPrintable(cp)) {
                sb.append(s, i, i + units);
            } else if (cp <= 0xFF) {
                sb.append(String.format(Locale.ROOT, "\\x%02x", cp));
            } else if (cp <= 0xFFFF) {
                sb.append(String.format(Locale.ROOT, "\\u%04x", cp));
            } else {
                sb.append(String.format(Locale.ROOT, "\\U%08x", cp));
            }
            i += units;
        }
        sb.append(quote);
    }

    /** Python's {@code str.isprintable()} for one code point, by Unicode 15.0 ({@link Unicode15}). */
    private static boolean isPrintable(int codePoint) {
        if (codePoint == ' ') {
            return true;
        }
        switch (Unicode15.getType(codePoint)) {
            case Character.CONTROL:
            case Character.FORMAT:
            case Character.SURROGATE:
            case Character.PRIVATE_USE:
            case Character.UNASSIGNED:
            case Character.LINE_SEPARATOR:
            case Character.PARAGRAPH_SEPARATOR:
            case Character.SPACE_SEPARATOR:
                return false;
            default:
                return true;
        }
    }

    private static void appendDateTimeRepr(StringBuilder sb, LocalDateTime local, ZoneOffset offset) {
        int micro = local.getNano() / 1000;
        sb.append("datetime.datetime(").append(local.getYear()).append(", ").append(local.getMonthValue())
                .append(", ").append(local.getDayOfMonth()).append(", ").append(local.getHour()).append(", ")
                .append(local.getMinute());
        if (local.getSecond() != 0 || micro != 0) {
            sb.append(", ").append(local.getSecond());
        }
        if (micro != 0) {
            sb.append(", ").append(micro);
        }
        if (offset != null) {
            sb.append(", tzinfo=");
            if (offset.getTotalSeconds() == 0) {
                sb.append("datetime.timezone.utc");
            } else {
                // repr(timedelta) normalises to days >= -1 and 0 <= seconds < 86400.
                long totalSeconds = offset.getTotalSeconds();
                long days = Math.floorDiv(totalSeconds, 86400L);
                long seconds = Math.floorMod(totalSeconds, 86400L);
                sb.append("datetime.timezone(datetime.timedelta(");
                if (days != 0) {
                    sb.append("days=").append(days);
                    if (seconds != 0) {
                        sb.append(", ");
                    }
                }
                if (seconds != 0) {
                    sb.append("seconds=").append(seconds);
                }
                sb.append("))");
            }
        }
        sb.append(')');
    }

    private static String isoFormat(OffsetDateTime value, char separator) {
        return isoFormat(value.toLocalDateTime(), value.getOffset(), separator);
    }

    private static String isoFormat(LocalDateTime local, ZoneOffset offset, char separator) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "%04d-%02d-%02d", local.getYear(), local.getMonthValue(),
                local.getDayOfMonth()));
        sb.append(separator);
        sb.append(String.format(Locale.ROOT, "%02d:%02d:%02d", local.getHour(), local.getMinute(), local.getSecond()));
        int micro = local.getNano() / 1000;
        if (micro != 0) {
            sb.append(String.format(Locale.ROOT, ".%06d", micro));
        }
        if (offset != null) {
            int total = offset.getTotalSeconds();
            int abs = Math.abs(total);
            sb.append(total < 0 ? '-' : '+')
                    .append(String.format(Locale.ROOT, "%02d:%02d", abs / 3600, (abs / 60) % 60));
        }
        return sb.toString();
    }
}
