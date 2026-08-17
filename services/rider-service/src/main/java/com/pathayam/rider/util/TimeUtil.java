package com.pathayam.rider.util;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

public final class TimeUtil {

    /** ISO-8601 UTC with a trailing Z and exactly millisecond precision, e.g. 2026-08-14T10:15:30.123Z. */
    public static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private TimeUtil() {
    }

    public static String format(Instant instant) {
        return instant == null ? null : ISO_MILLIS.format(instant);
    }

    public static Instant nowTruncated() {
        return Instant.now();
    }
}
