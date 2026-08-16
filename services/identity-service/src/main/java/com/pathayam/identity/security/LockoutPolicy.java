package com.pathayam.identity.security;

import java.time.Instant;

/**
 * Encapsulates the account-lockout policy: an account locks at exactly
 * {@value #THRESHOLD} consecutive failures, stays locked for
 * {@value #DURATION_SECONDS} seconds, and unlocks once that window has passed.
 * Kept free of Spring and persistence so it can be unit tested in isolation.
 */
public final class LockoutPolicy {

    public static final int THRESHOLD = SecurityConstants.LOCK_THRESHOLD;
    public static final long DURATION_SECONDS = SecurityConstants.LOCK_DURATION_SECONDS;

    private LockoutPolicy() {
    }

    /**
     * @return true if the account is currently locked, i.e. its lock window has not yet passed.
     */
    public static boolean isLocked(Instant lockedUntil) {
        return lockedUntil != null && lockedUntil.isAfter(Instant.now());
    }

    /**
     * @return true if, after a failed attempt, the account must be locked.
     */
    public static boolean shouldLock(int failedAttemptsAfterIncrement) {
        return failedAttemptsAfterIncrement >= THRESHOLD;
    }

    /**
     * @return the instant at which an account locked now becomes unlocked.
     */
    public static Instant lockUntil() {
        return Instant.now().plusSeconds(DURATION_SECONDS);
    }
}
