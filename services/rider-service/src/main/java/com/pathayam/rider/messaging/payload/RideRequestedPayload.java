package com.pathayam.rider.messaging.payload;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * pathayam.ride.requested (CONTRACTS.md §7.3). Deliberately has no
 * vehicleType field - the contract is frozen and Matching's DTO may reject
 * an unknown field.
 */
public record RideRequestedPayload(
        UUID rideRequestId,
        UUID riderId,
        double pickupLatitude,
        double pickupLongitude,
        String pickupAddress,
        double dropoffLatitude,
        double dropoffLongitude,
        String dropoffAddress,
        double estimatedDistanceKm,
        BigDecimal estimatedFare,
        Instant requestedAt
) {
}
