package com.pathayam.driver.util;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PublishThrottleTest {

    @Test
    void tenCallsInQuickSuccessionYieldExactlyOneAcquire() {
        // edge case B39: 10 calls within the throttle window yield 1 publish
        PublishThrottle throttle = new PublishThrottle(3);
        UUID driverId = UUID.randomUUID();

        int acquired = 0;
        for (int i = 0; i < 10; i++) {
            if (throttle.tryAcquire(driverId)) {
                acquired++;
            }
        }
        assertThat(acquired).isEqualTo(1);
    }

    @Test
    void differentDriversAreThrottledIndependently() {
        PublishThrottle throttle = new PublishThrottle(3);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();

        assertThat(throttle.tryAcquire(a)).isTrue();
        assertThat(throttle.tryAcquire(b)).isTrue();
        assertThat(throttle.tryAcquire(a)).isFalse();
        assertThat(throttle.tryAcquire(b)).isFalse();
    }

    @Test
    void acquiresAgainAfterTheWindowElapses() throws InterruptedException {
        PublishThrottle throttle = new PublishThrottle(0); // zero-second window: always allowed
        UUID driverId = UUID.randomUUID();
        assertThat(throttle.tryAcquire(driverId)).isTrue();
        Thread.sleep(10);
        assertThat(throttle.tryAcquire(driverId)).isTrue();
    }
}
