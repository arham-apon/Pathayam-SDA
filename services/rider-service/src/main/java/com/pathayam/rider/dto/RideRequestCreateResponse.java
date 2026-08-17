package com.pathayam.rider.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RideRequestCreateResponse(
        UUID rideRequestId,
        String status,
        double estimatedDistanceKm,
        BigDecimal estimatedFare,
        Instant requestedAt
) {
}
