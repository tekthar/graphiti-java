// Copyright 2024, Zep Software, Inc.
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti_core/utils/datetime_utils.py (Graphiti v0.31.2), by way of graphiti-net.

package com.tekthar.graphiti.utils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * UTC helpers. Every timestamp graphiti-java stores is in UTC. Timestamps are {@link OffsetDateTime}, as .NET's
 * {@code DateTimeOffset} and Python's aware {@code datetime}; drivers return them with offset {@link ZoneOffset#UTC}.
 */
public final class DateTimeUtils {
    private DateTimeUtils() {
    }

    /** The current time in UTC. */
    public static OffsetDateTime utcNow() {
        return utcNow(null);
    }

    /** The current time in UTC from {@code clock}, or the system clock when it is {@code null}. */
    public static OffsetDateTime utcNow(Clock clock) {
        Instant now = clock == null ? Instant.now() : clock.instant();
        return OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
    }

    /** Converts a timestamp to UTC, passing {@code null} through. */
    public static OffsetDateTime ensureUtc(OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(ZoneOffset.UTC);
    }

    /**
     * Converts a timestamp with no time zone to UTC. It is taken to be UTC already, as upstream does with naive
     * datetimes.
     */
    public static OffsetDateTime ensureUtc(LocalDateTime value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    /** Converts an instant to a UTC timestamp, passing {@code null} through. */
    public static OffsetDateTime ensureUtc(Instant value) {
        return value == null ? null : OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
