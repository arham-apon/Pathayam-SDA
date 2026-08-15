package com.pathayam.driver.messaging.payload;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record PaymentSettledPayload(
        UUID paymentId,
        UUID tripId,
        UUID riderId,
        UUID driverId,
        BigDecimal amount,
        String currency,
        String status,
        String method,
        Instant settledAt
) {
}
