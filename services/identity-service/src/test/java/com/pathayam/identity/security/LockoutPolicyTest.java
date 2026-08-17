package com.pathayam.identity.security;

import com.pathayam.identity.domain.User;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for LockoutPolicy: the account locks at exactly 5 failures, unlocks after
 * the 15-minute window passes, and a successful login resets the counter.
 */
class LockoutPolicyTest {

    @Test
    void locksAtExactlyFiveFailures() {
        assertThat(LockoutPolicy.shouldLock(4)).isFalse();
        assertThat(LockoutPolicy.shouldLock(5)).isTrue();
        assertThat(LockoutPolicy.shouldLock(6)).isTrue();
    }

    @Test
    void lockWindowIsFifteenMinutes() {
        assertThat(LockoutPolicy.DURATION_SECONDS).isEqualTo(15L * 60);
    }

    @Test
    void isLockedWhileWindowActiveAndUnlockedAfterItPasses() {
        Instant now = Instant.now();
        assertThat(LockoutPolicy.isLocked(now.plusSeconds(100))).isTrue();
        assertThat(LockoutPolicy.isLocked(now.minusSeconds(1))).isFalse();
        assertThat(LockoutPolicy.isLocked(null)).isFalse();
    }

    @Test
    void userLocksAfterFiveRecordedFailures() {
        User user = new User(UUID.randomUUID(), "r@example.com", "r@example.com",
                "hash", "Rider", "+8801700000001");
        for (int i = 0; i < 5; i++) {
            user.recordFailedAttempt();
        }
        assertThat(user.isLocked()).isTrue();
        assertThat(user.getStatus()).isEqualTo("LOCKED");
        assertThat(user.getFailedAttempts()).isEqualTo(5);
    }

    @Test
    void userIsNotLockedBeforeReachingThreshold() {
        User user = new User(UUID.randomUUID(), "r@example.com", "r@example.com",
                "hash", "Rider", "+8801700000001");
        user.recordFailedAttempt();
        user.recordFailedAttempt();
        user.recordFailedAttempt();
        user.recordFailedAttempt();
        assertThat(user.isLocked()).isFalse();
        assertThat(user.getStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void successfulLoginResetsCounterAndClearsLock() {
        User user = new User(UUID.randomUUID(), "r@example.com", "r@example.com",
                "hash", "Rider", "+8801700000001");
        for (int i = 0; i < 5; i++) {
            user.recordFailedAttempt();
        }
        assertThat(user.isLocked()).isTrue();

        user.resetFailedAttempts();
        assertThat(user.getFailedAttempts()).isZero();
        assertThat(user.isLocked()).isFalse();
        assertThat(user.getStatus()).isEqualTo("ACTIVE");
    }
}
