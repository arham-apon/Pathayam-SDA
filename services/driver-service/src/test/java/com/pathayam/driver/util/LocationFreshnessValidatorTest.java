package com.pathayam.driver.util;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

class LocationFreshnessValidatorTest {

    @Test
    void olderOrEqualRecordedAtIsStale() {
        // edge case B36
        Instant stored = Instant.now();
        Instant older = stored.minusSeconds(5);
        assertThat(LocationFreshnessValidator.isStale(older, stored)).isTrue();
        assertThat(LocationFreshnessValidator.isStale(stored, stored)).isTrue();
    }

    @Test
    void newerRecordedAtIsNotStale() {
        Instant stored = Instant.now();
        Instant newer = stored.plusSeconds(1);
        assertThat(LocationFreshnessValidator.isStale(newer, stored)).isFalse();
    }

    @Test
    void noExistingLocationIsNeverStale() {
        assertThat(LocationFreshnessValidator.isStale(Instant.now(), null)).isFalse();
    }

    @Test
    void fiveMinutesInTheFutureIsRejected() {
        // edge case B37
        Instant now = Instant.now();
        Instant future = now.plus(5, ChronoUnit.MINUTES);
        assertThat(LocationFreshnessValidator.isTooFarInFuture(future, now)).isTrue();
    }

    @Test
    void withinThirtySecondsIsAccepted() {
        Instant now = Instant.now();
        Instant future = now.plusSeconds(15);
        assertThat(LocationFreshnessValidator.isTooFarInFuture(future, now)).isFalse();
    }
}
