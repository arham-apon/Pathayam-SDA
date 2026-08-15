package com.pathayam.rider.dto;

import java.time.Instant;
import java.util.UUID;

public record RiderProfileResponse(
        UUID id,
        String fullName,
        String phone,
        String email,
        String homeAddress,
        Double rating,
        int ratingCount,
        int totalTrips,
        Instant createdAt
) {
}
