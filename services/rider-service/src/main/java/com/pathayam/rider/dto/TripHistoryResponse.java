package com.pathayam.rider.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TripHistoryResponse(
        UUID tripId,
        String status,
        String pickupAddress,
        String dropoffAddress,
        BigDecimal distanceKm,
        Integer durationSeconds,
        BigDecimal fare,
        String paymentStatus,
        Short driverRatingGiven,
        Instant startedAt,
        Instant endedAt
) {
}
