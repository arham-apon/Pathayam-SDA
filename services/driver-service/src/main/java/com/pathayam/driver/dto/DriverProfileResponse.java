package com.pathayam.driver.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record DriverProfileResponse(
        UUID id,
        String fullName,
        String phone,
        String email,
        String licenseNumber,
        String verificationStatus,
        String availability,
        Double rating,
        int ratingCount,
        Double acceptanceRate,
        int totalTrips,
        BigDecimal lifetimeEarnings,
        Instant createdAt
) {
}
