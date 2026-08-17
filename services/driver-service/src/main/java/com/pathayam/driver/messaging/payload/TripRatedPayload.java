package com.pathayam.driver.messaging.payload;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TripRatedPayload(
        UUID tripId,
        UUID raterId,
        UUID rateeId,
        String direction,
        int score,
        String comment,
        Instant ratedAt
) {
}
