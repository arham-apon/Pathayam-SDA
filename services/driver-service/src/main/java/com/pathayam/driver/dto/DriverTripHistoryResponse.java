package com.pathayam.driver.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record DriverTripHistoryResponse(
        UUID tripId,
        String status,
        BigDecimal distanceKm,
        Integer durationSeconds,
        BigDecimal fare,
        BigDecimal driverEarnings,
        BigDecimal cancellationFee,
        Short riderRatingGiven,
        Instant startedAt,
        Instant endedAt
) {
}
