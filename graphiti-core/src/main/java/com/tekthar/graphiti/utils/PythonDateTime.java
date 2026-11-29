// Copyright 2001-2024, Python Software Foundation
// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Translated from datetime_fromisoformat and its helpers in Modules/_datetimemodule.c (CPython 3.13, PSF License
// Version 2; see THIRD-PARTY-NOTICES.md), by way of graphiti-net's Utils/PythonDateTime.cs.

package com.tekthar.graphiti.utils;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.Year;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Python's {@code datetime.fromisoformat()}: accepts exactly what CPython 3.13 accepts, so LLM-produced timestamps
 * parse (or fail) as they do upstream.
 */
public final class PythonDateTime {
    private static final LocalDateTime MIN = LocalDateTime.of(1, 1, 1, 0, 0);
    private static final LocalDateTime MAX = LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000);

    private PythonDateTime() {
    }

    /** A parsed datetime: the wall-clock time and, for an aware datetime, its UTC offset. */
    public static final class Parsed {
        private final LocalDateTime local;
        private final Duration offset;

        Parsed(LocalDateTime local, Duration offset) {
            this.local = local;
            this.offset = offset;
        }

        /** The wall-clock date and time. */
        public LocalDateTime getLocal() {
            return local;
        }

        /** The UTC offset, or {@code null} for a naive datetime. It may have seconds and microseconds. */
        public Duration getOffset() {
            return offset;
        }

        /**
         * The instant in UTC (a naive datetime is taken to be UTC), or {@code null} when it falls outside years 1 to
         * 9999.
         */
        public OffsetDateTime toUtc() {
            LocalDateTime utc;
            try {
                utc = offset == null ? local : local.minus(offset);
            } catch (java.time.DateTimeException e) {
                return null;
            }
            if (utc.isBefore(MIN) || utc.isAfter(MAX)) {
                return null;
            }
            return utc.atOffset(ZoneOffset.UTC);
        }
    }

    /**
     * Parses text the way {@code datetime.fromisoformat(text)} does.
     *
     * @return the parsed datetime, or {@code null} where Python raises {@code ValueError}
     */
    public static Parsed tryFromIsoFormat(String text) {
        Objects.requireNonNull(text, "text");

        // _sanitize_isoformat_str: at least 7 code points; a lone surrogate is allowed only as the separator.
        int[] codePoints = text.codePoints().toArray();
        if (codePoints.length < 7) {
            return null;
        }
        for (int position : new int[] {7, 8, 10}) {
            if (position > codePoints.length) {
                break;
            }
            if (position < codePoints.length && codePoints[position] >= 0xD800 && codePoints[position] <= 0xDFFF) {
                codePoints[position] = 'T';
                break;
            }
        }
        for (int cp : codePoints) {
            if (cp >= 0xD800 && cp <= 0xDFFF) {
                return null; // UnicodeEncodeError: not encodable as UTF-8
            }
        }

        byte[] bytes = new String(codePoints, 0, codePoints.length).getBytes(StandardCharsets.UTF_8);
        CString s = new CString(bytes);
        int len = bytes.length;
        int separator = findSeparator(s, len);

        int[] date = new int[3];
        int rv = parseDate(s, 0, separator, date);
        int[] time = new int[6]; // hour, minute, second, microsecond, tzOffset, tzMicrosecond
        if (rv == 0 && len > separator) {
            int p = separator;
            int lead = s.at(p);
            if ((lead & 0x80) == 0) {
                p += 1;
            } else if ((lead & 0xf0) == 0xe0) {
                p += 3;
            } else if ((lead & 0xf0) == 0xf0) {
                p += 4;
            } else {
                p += 2;
            }
            rv = parseTime(s, p, len - p, time);
        }
        if (rv < 0) {
            return null;
        }

        Duration offset = null;
        if (rv == 1) {
            // new_delta(0, tzoffset, tz_useconds, normalize=1), then new_timezone: strictly within a day.
            long micros = time[4] * 1_000_000L + time[5];
            if (micros <= -86_400_000_000L || micros >= 86_400_000_000L) {
                return null;
            }
            offset = Duration.of(micros, ChronoUnit.MICROS);
        }

        int year = date[0];
        int month = date[1];
        int day = date[2];
        // check_date_args and check_time_args.
        if (year < 1 || year > 9999 || month < 1 || month > 12 || day < 1
                || day > LocalDate.of(year, month, 1).lengthOfMonth() || time[0] < 0 || time[0] > 23 || time[1] < 0
                || time[1] > 59 || time[2] < 0 || time[2] > 59 || time[3] < 0 || time[3] > 999_999) {
            return null;
        }
        return new Parsed(LocalDateTime.of(year, month, day, time[0], time[1], time[2], time[3] * 1000), offset);
    }

    // _find_isoformat_datetime_separator, on the UTF-8 bytes.
    private static int findSeparator(CString s, int len) {
        if (len == 7) {
            return 7;
        }
        if (s.at(4) == '-') {
            if (s.at(5) == 'W') {
                if (len < 8) {
                    return -1;
                }
                if (len > 8 && s.at(8) == '-') {
                    if (len == 9) {
                        return -1;
                    }
                    return len > 10 && isDigit(s.at(10)) ? 8 : 10;
                }
                return 8;
            }
            return 10;
        }
        if (s.at(4) == 'W') {
            int idx = 7;
            for (; idx < len; idx++) {
                if (!isDigit(s.at(idx))) {
                    break;
                }
            }
            if (idx < 9) {
                return idx;
            }
            return idx % 2 == 0 ? 7 : 8;
        }
        return 8;
    }

    // parse_isoformat_date. date = {year, month, day}.
    private static int parseDate(CString s, int start, int len, int[] date) {
        if (len < 0) {
            // A separator position of -1 makes CPython read the date from a pointer before the text; the date digits
            // never parse there, so it fails.
            return -1;
        }
        int[] p = {start};
        int[] value = new int[1];
        if (!parseDigits(s, p, value, 4)) {
            return -1;
        }
        date[0] = value[0];
        boolean usesSeparator = s.at(p[0]) == '-';
        if (usesSeparator) {
            p[0]++;
        }
        if (s.at(p[0]) == 'W') {
            p[0]++;
            int[] isoWeek = new int[1];
            int[] isoDay = new int[1];
            if (!parseDigits(s, p, isoWeek, 2)) {
                return -3;
            }
            if (p[0] < len) {
                if (usesSeparator && s.at(p[0]++) != '-') {
                    return -2;
                }
                if (!parseDigits(s, p, isoDay, 1)) {
                    return -4;
                }
            } else {
                isoDay[0] = 1;
            }
            return isoToYmd(date[0], isoWeek[0], isoDay[0], date) ? 0 : -5;
        }
        value[0] = 0;
        if (!parseDigits(s, p, value, 2)) {
            return -1;
        }
        date[1] = value[0];
        if (usesSeparator && s.at(p[0]++) != '-') {
            return -2;
        }
        value[0] = 0;
        if (!parseDigits(s, p, value, 2)) {
            return -1;
        }
        date[2] = value[0];
        return 0;
    }

    // iso_to_ymd. Fails where CPython returns an error, or where the result leaves the datetime range (which CPython's
    // datetime constructor then rejects).
    private static boolean isoToYmd(int isoYear, int isoWeek, int isoDay, int[] date) {
        if (isoYear < 1 || isoYear > 9999) {
            return false;
        }
        LocalDate firstDay = LocalDate.of(isoYear, 1, 1);
        int firstWeekday = firstDay.getDayOfWeek().getValue() - DayOfWeek.MONDAY.getValue(); // Monday = 0
        if (isoWeek <= 0 || isoWeek >= 53) {
            if (!(isoWeek == 53 && (firstWeekday == 3 || (firstWeekday == 2 && Year.isLeap(isoYear))))) {
                return false;
            }
        }
        if (isoDay <= 0 || isoDay >= 8) {
            return false;
        }
        // iso_week1_monday.
        long week1Monday = firstDay.toEpochDay() - firstWeekday + (firstWeekday > 3 ? 7 : 0);
        long target = week1Monday + (isoWeek - 1) * 7L + isoDay - 1;
        if (target < LocalDate.of(1, 1, 1).toEpochDay() || target > LocalDate.of(9999, 12, 31).toEpochDay()) {
            return false;
        }
        LocalDate result = LocalDate.ofEpochDay(target);
        date[0] = result.getYear();
        date[1] = result.getMonthValue();
        date[2] = result.getDayOfMonth();
        return true;
    }

    // parse_hh_mm_ss_ff. hms = {hour, minute, second, microsecond}. Returns a negative code on failure, 1 when text is
    // left before the end, 0 at the end.
    private static int parseHhMmSsFf(CString s, int start, int pEnd, int[] hms) {
        int[] p = {start};
        int[] values = new int[3];
        hms[3] = 0;
        boolean hasSeparator = true;
        for (int i = 0; i < 3; i++) {
            int[] value = new int[1];
            if (!parseDigits(s, p, value, 2)) {
                copy(values, hms);
                return -3;
            }
            values[i] = value[0];
            int c = s.at(p[0]++);
            if (i == 0) {
                hasSeparator = c == ':';
            }
            if (c == '.' || c == ',') {
                if (p[0] >= pEnd) {
                    copy(values, hms);
                    return -3;
                }
                break;
            }
            if (p[0] >= pEnd) {
                copy(values, hms);
                return c != 0 ? 1 : 0;
            }
            if (hasSeparator && c == ':') {
                continue;
            }
            if (!hasSeparator) {
                p[0]--;
            } else {
                copy(values, hms);
                return -4;
            }
        }
        copy(values, hms);
        int remaining = pEnd - p[0];
        int toParse = Math.min(remaining, 6);
        int[] micro = new int[1];
        if (!parseDigits(s, p, micro, toParse)) {
            return -3;
        }
        if (toParse < 6) {
            // CPython indexes its correction table with to_parse - 1; to_parse is never 0 here because a decimal mark
            // must be followed by something, and the loop above only falls through after one.
            int[] correction = {100000, 10000, 1000, 100, 10};
            micro[0] *= correction[Math.max(0, toParse - 1)];
        }
        hms[3] = micro[0];
        while (isDigit(s.at(p[0]))) {
            p[0]++;
        }
        return s.at(p[0]) != 0 ? 1 : 0;
    }

    private static void copy(int[] values, int[] hms) {
        hms[0] = values[0];
        hms[1] = values[1];
        hms[2] = values[2];
    }

    // parse_isoformat_time. time = {hour, minute, second, microsecond, tzOffset, tzMicrosecond}.
    // 0: no offset; 1: with offset; negative: invalid.
    private static int parseTime(CString s, int p, int len, int[] time) {
        int pEnd = p + len;
        int tzPos = p;
        do {
            int c = s.at(tzPos);
            if (c == 'Z' || c == '+' || c == '-') {
                break;
            }
        } while (++tzPos < pEnd);

        int[] hms = new int[4];
        int rv = parseHhMmSsFf(s, p, tzPos, hms);
        time[0] = hms[0];
        time[1] = hms[1];
        time[2] = hms[2];
        time[3] = hms[3];
        if (rv < 0) {
            return rv;
        }
        if (tzPos == pEnd) {
            return rv == 1 ? -5 : 0;
        }
        if (s.at(tzPos) == 'Z') {
            return s.at(tzPos + 1) != 0 ? -5 : 1;
        }
        int sign = s.at(tzPos) == '-' ? -1 : 1;
        tzPos++;
        int[] tz = new int[4];
        rv = parseHhMmSsFf(s, tzPos, pEnd, tz);
        time[4] = sign * (tz[0] * 3600 + tz[1] * 60 + tz[2]);
        time[5] = sign * tz[3];
        return rv != 0 ? -5 : 1;
    }

    private static boolean parseDigits(CString s, int[] p, int[] value, int count) {
        for (int i = 0; i < count; i++) {
            int digit = s.at(p[0]++) - '0';
            if (digit < 0 || digit > 9) {
                return false;
            }
            value[0] = value[0] * 10 + digit;
        }
        return true;
    }

    private static boolean isDigit(int c) {
        return c >= '0' && c <= '9';
    }

    // The UTF-8 bytes as CPython sees them: NUL-terminated, so reads at or past the end give 0.
    private static final class CString {
        private final byte[] bytes;

        CString(byte[] bytes) {
            this.bytes = bytes;
        }

        int at(int index) {
            return index >= 0 && index < bytes.length ? bytes[index] & 0xff : 0;
        }
    }
}
