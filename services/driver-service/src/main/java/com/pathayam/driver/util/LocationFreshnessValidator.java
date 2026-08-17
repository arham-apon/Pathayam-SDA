package com.pathayam.driver.util;

import java.time.Duration;
import java.time.Instant;

/** Pure logic behind edge cases B36 (stale ping) and B37 (future ping). */
public final class LocationFreshnessValidator {

    public static final Duration FUTURE_TOLERANCE = Duration.ofSeconds(30);

    private LocationFreshnessValidator() {
    }

    /** True when the incoming ping is not newer than what is already stored - drop it, change nothing. */
    public static boolean isStale(Instant incoming, Instant stored) {
        return stored != null && !incoming.isAfter(stored);
    }

    /** True when the incoming ping claims to be from more than 30s in the future - reject outright. */
    public static boolean isTooFarInFuture(Instant incoming, Instant now) {
        return incoming.isAfter(now.plus(FUTURE_TOLERANCE));
    }
}
