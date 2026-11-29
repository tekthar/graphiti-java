// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/maintenance/temporal_edge_utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.maintenance;

import com.tekthar.graphiti.utils.Unicode15;
import com.tekthar.graphiti.models.EntityEdge;
import com.tekthar.graphiti.utils.DateTimeUtils;
import com.tekthar.graphiti.utils.PythonDateTime;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.regex.Pattern;

/** Helpers for normalising the time window of a fact (entity edge). */
public final class TemporalEdgeUtils {
    // Upstream's patterns, compiled with Python's re.IGNORECASE semantics (see pythonIgnoreCase).
    private static final Pattern FUTURE_ASSERTION = pythonIgnoreCase(
            "\\b(will|shall|is going to|are going to|going to|plans? to|planned to|planning to|intends? to|intended to"
                    + "|expects? to|expected to|promises? to|promised to|scheduled to|is scheduled to|are scheduled to"
                    + "|set to|aims? to|aimed to|committed to)\\b|[a-z]+'ll\\b");

    private static final Pattern DEADLINE = pythonIgnoreCase("\\b(by|before|no later than|deadline|due by|due on)\\b");

    private static final Pattern ONGOING_STATE_END = pythonIgnoreCase(
            "\\b(until|through|thru|expires?|expired|ends?|ended|ending|stops?|stopped|ceases?|ceased|no longer)\\b");

    private TemporalEdgeUtils() {
    }

    /**
     * The normalised start and end of a fact.
     */
    public static final class TemporalBounds {
        private final OffsetDateTime validAt;
        private final OffsetDateTime invalidAt;

        public TemporalBounds(OffsetDateTime validAt, OffsetDateTime invalidAt) {
            this.validAt = validAt;
            this.invalidAt = invalidAt;
        }

        /** The start, or {@code null}. */
        public OffsetDateTime getValidAt() {
            return validAt;
        }

        /** The end, or {@code null}. */
        public OffsetDateTime getInvalidAt() {
            return invalidAt;
        }
    }

    /**
     * Normalises the time window of a future-tense assertion (a plan, promise or scheduled event).
     *
     * <p>For planned, promised or scheduled facts, {@code valid_at} is the statement's reference time, not the future
     * occurrence or deadline date; the future date stays in the fact text or typed attributes. {@code invalid_at} is
     * only for facts that stop being true, so a soft deadline like "will complete by Friday" is dropped. Every returned
     * timestamp is in UTC, even when the fact is not future-tense.
     *
     * @param fact the fact text
     * @param referenceTime when the fact was stated; without it nothing changes except the UTC conversion
     * @param validAt the extracted start
     * @param invalidAt the extracted end
     * @return the normalised start and end
     */
    public static TemporalBounds normalizeFutureTemporalBounds(String fact, OffsetDateTime referenceTime,
            OffsetDateTime validAt, OffsetDateTime invalidAt) {
        Objects.requireNonNull(fact, "fact");
        OffsetDateTime referenceTimeUtc = DateTimeUtils.ensureUtc(referenceTime);
        OffsetDateTime validAtUtc = DateTimeUtils.ensureUtc(validAt);
        OffsetDateTime invalidAtUtc = DateTimeUtils.ensureUtc(invalidAt);

        if (referenceTimeUtc == null || !FUTURE_ASSERTION.matcher(fact).find()) {
            return new TemporalBounds(validAtUtc, invalidAtUtc);
        }
        if (validAtUtc == null || validAtUtc.isAfter(referenceTimeUtc)) {
            validAtUtc = referenceTimeUtc;
        }
        if (invalidAtUtc != null && invalidAtUtc.isAfter(referenceTimeUtc) && DEADLINE.matcher(fact).find()
                && !ONGOING_STATE_END.matcher(fact).find()) {
            invalidAtUtc = null;
        }
        return new TemporalBounds(validAtUtc, invalidAtUtc);
    }

    /**
     * Parses ISO 8601 timestamps onto an edge, then normalises future-tense bounds with
     * {@link #normalizeFutureTemporalBounds}. A value that does not parse leaves the edge's field unchanged.
     *
     * @param edge the edge to update
     * @param validAt the start, as ISO 8601 text, or {@code null}/empty
     * @param invalidAt the end, as ISO 8601 text, or {@code null}/empty
     * @param referenceTime when the fact was stated
     */
    public static void applyExtractedTimestamps(EntityEdge edge, String validAt, String invalidAt,
            OffsetDateTime referenceTime) {
        Objects.requireNonNull(edge, "edge");
        if (validAt != null && !validAt.isEmpty()) {
            OffsetDateTime parsed = tryParseIsoDateTime(validAt);
            if (parsed != null) {
                edge.setValidAt(parsed);
            }
        }
        if (invalidAt != null && !invalidAt.isEmpty()) {
            OffsetDateTime parsed = tryParseIsoDateTime(invalidAt);
            if (parsed != null) {
                edge.setInvalidAt(parsed);
            }
        }
        TemporalBounds bounds = normalizeFutureTemporalBounds(edge.getFact(), referenceTime, edge.getValidAt(),
                edge.getInvalidAt());
        edge.setValidAt(bounds.getValidAt());
        edge.setInvalidAt(bounds.getInvalidAt());
    }

    /**
     * Upstream's {@code ensure_utc(datetime.fromisoformat(text.replace('Z', '+00:00')))}: parses a timestamp the way
     * Python 3.13 does (see {@link PythonDateTime}), taking a value without an offset to be UTC, and returns it in UTC.
     *
     * <p>Deliberate deviation (as graphiti-net): where the conversion to UTC leaves the range of datetimes
     * ({@code 0001-01-01T00:00+01:00}), Python raises {@code OverflowError}, which upstream does not catch, so one odd
     * timestamp from the LLM fails the whole extraction. The port treats such a value as unparseable instead.
     *
     * @return the timestamp in UTC, or {@code null} when it does not parse
     */
    public static OffsetDateTime tryParseIsoDateTime(String text) {
        Objects.requireNonNull(text, "text");
        PythonDateTime.Parsed parsed = PythonDateTime.tryFromIsoFormat(text.replace("Z", "+00:00"));
        return parsed == null ? null : parsed.toUtc();
    }

    /**
     * Builds a Java regex that matches as Python's {@code re.compile(pattern, re.IGNORECASE)} does on {@code str}, for
     * patterns made of ASCII letters, {@code \b}, {@code [a-z]} and plain punctuation. Python folds case with the
     * simple Unicode mapping, so {@code i} also matches {@code İ} and {@code ı}, {@code k} the Kelvin sign, and
     * {@code s} the long s; and Python's word characters are letters, numbers and {@code _}, so a combining mark is a
     * word boundary in Python.
     */
    private static Pattern pythonIgnoreCase(String pattern) {
        String word = "[" + Unicode15.letterOrNumberClass() + "_]";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (pattern.startsWith("\\b", i)) {
                sb.append("(?:(?<=").append(word).append(")(?!").append(word).append(")|(?<!").append(word)
                        .append(")(?=").append(word).append("))");
                i++;
            } else if (pattern.startsWith("[a-z]", i)) {
                sb.append("[a-zA-ZİıſK]");
                i += 4;
            } else if (c >= 'a' && c <= 'z') {
                sb.append('[').append(c).append(Character.toUpperCase(c));
                if (c == 'i') {
                    sb.append("İı");
                } else if (c == 'k') {
                    sb.append('K');
                } else if (c == 's') {
                    sb.append('ſ');
                }
                sb.append(']');
            } else {
                sb.append(c);
            }
        }
        return Pattern.compile(sb.toString());
    }
}
