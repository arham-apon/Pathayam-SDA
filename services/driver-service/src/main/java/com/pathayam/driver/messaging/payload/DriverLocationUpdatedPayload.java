package com.pathayam.driver.messaging.payload;

import java.time.Instant;
import java.util.UUID;

/** pathayam.driver.location.updated (CONTRACTS.md §7.3). */
public record DriverLocationUpdatedPayload(
        UUID driverId,
        double latitude,
        double longitude,
        Double headingDegrees,
        Double speedKph,
        Instant recordedAt
) {
}
