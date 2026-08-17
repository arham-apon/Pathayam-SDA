package com.pathayam.rider.dto;

import java.math.BigDecimal;

public record FareEstimateResponse(
        double distanceKm,
        int estimatedDurationMinutes,
        BigDecimal estimatedFare,
        String currency,
        double surgeMultiplier,
        String advisory
) {
}
