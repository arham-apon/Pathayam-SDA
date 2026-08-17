package com.pathayam.rider.messaging.payload;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record NoDriverFoundPayload(
        UUID rideRequestId,
        UUID riderId,
        int attempts,
        Instant decidedAt
) {
}
