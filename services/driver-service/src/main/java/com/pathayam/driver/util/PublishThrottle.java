package com.pathayam.driver.util;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Throttles RabbitMQ publishes per driver to at most one every N seconds,
 * independent of how often the row is persisted (edge case B39). A
 * ConcurrentHashMap of last-published instants is enough - no need for a
 * scheduler or external store since this only has to survive one process's
 * lifetime and a restart naturally resets it to "publish immediately".
 */
@Component
public class PublishThrottle {

    private final ConcurrentHashMap<UUID, Instant> lastPublished = new ConcurrentHashMap<>();
    private final Duration interval;

    public PublishThrottle(@Value("${pathayam.driver.location-publish-throttle-seconds:3}") long seconds) {
        this.interval = Duration.ofSeconds(seconds);
    }

    /** Returns true and records "now" if this driver may publish now; false if still within the throttle window. */
    public boolean tryAcquire(UUID driverId) {
        Instant now = Instant.now();
        Instant[] result = new Instant[1];
        lastPublished.compute(driverId, (id, last) -> {
            if (last == null || Duration.between(last, now).compareTo(interval) >= 0) {
                result[0] = now;
                return now;
            }
            result[0] = null;
            return last;
        });
        return result[0] != null;
    }
}
