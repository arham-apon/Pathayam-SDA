package com.pathayam.driver.dto;

import java.time.Instant;
import java.util.UUID;

public record VehicleResponse(
        UUID id,
        String vehicleType,
        String make,
        String model,
        int year,
        String plateNumber,
        String colour,
        int seats,
        boolean primary,
        Instant createdAt
) {
}
