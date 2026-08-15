package com.pathayam.driver.messaging.payload;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record RideMatchedPayload(
        UUID rideRequestId,
        UUID riderId,
        UUID driverId,
        UUID tripId,
        String vehicleType,
        Instant matchedAt,
        double pickupLatitude,
        double pickupLongitude,
        double dropoffLatitude,
        double dropoffLongitude,
        double estimatedDistanceKm,
        BigDecimal estimatedFare
) {
}
