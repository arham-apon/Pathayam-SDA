package com.pathayam.driver.messaging.payload;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TripStatusChangedPayload(
        UUID tripId,
        UUID rideRequestId,
        UUID riderId,
        UUID driverId,
        String previousStatus,
        String status,
        double distanceKm,
        int durationSeconds,
        BigDecimal fare,
        BigDecimal cancellationFee,
        Instant changedAt
) {
}
