package com.pathayam.rider.messaging.payload;

import java.time.Instant;
import java.util.UUID;

/** pathayam.ride.cancelled (CONTRACTS.md §7.3). */
public record RideCancelledPayload(
        UUID rideRequestId,
        UUID riderId,
        String reason,
        Instant cancelledAt
) {
}
