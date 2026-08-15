package com.pathayam.driver.dto;

import java.util.UUID;

public record NearbyDriverResponse(
        UUID driverId,
        double latitude,
        double longitude,
        double distanceKm,
        Double rating,
        String vehicleType
) {
}
