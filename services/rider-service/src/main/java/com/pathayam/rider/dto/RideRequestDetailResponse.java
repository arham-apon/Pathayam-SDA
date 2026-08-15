package com.pathayam.rider.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record RideRequestDetailResponse(
        UUID rideRequestId,
        String status,
        UUID matchedTripId,
        UUID matchedDriverId,
        String pickupAddress,
        String dropoffAddress,
        BigDecimal estimatedFare,
        Instant requestedAt,
        Instant resolvedAt
) {
}
