package com.pathayam.driver.dto;

import jakarta.validation.constraints.*;

import java.time.Instant;

public record LocationPingRequest(
        @NotNull(message = "latitude is required")
        @DecimalMin(value = "-90.0", message = "latitude must be between -90 and 90")
        @DecimalMax(value = "90.0", message = "latitude must be between -90 and 90") Double latitude,
        @NotNull(message = "longitude is required")
        @DecimalMin(value = "-180.0", message = "longitude must be between -180 and 180")
        @DecimalMax(value = "180.0", message = "longitude must be between -180 and 180") Double longitude,
        @DecimalMin(value = "0.0", message = "headingDegrees must be between 0 and 360")
        @DecimalMax(value = "360.0", message = "headingDegrees must be between 0 and 360") Double headingDegrees,
        @DecimalMin(value = "0.0", message = "speedKph must be between 0 and 300")
        @DecimalMax(value = "300.0", message = "speedKph must be between 0 and 300") Double speedKph,
        @NotNull(message = "recordedAt is required") Instant recordedAt
) {
}
