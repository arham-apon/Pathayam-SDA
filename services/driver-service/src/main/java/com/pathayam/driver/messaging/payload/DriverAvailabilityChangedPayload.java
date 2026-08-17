package com.pathayam.driver.messaging.payload;

import java.time.Instant;
import java.util.UUID;

/** pathayam.driver.availability.changed (CONTRACTS.md §7.3). */
public record DriverAvailabilityChangedPayload(
        UUID driverId,
        String status,
        String vehicleType,
        double rating,
        double acceptanceRate,
        Instant changedAt
) {
}
