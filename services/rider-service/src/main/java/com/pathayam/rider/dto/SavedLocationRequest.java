package com.pathayam.rider.dto;

import jakarta.validation.constraints.*;

public record SavedLocationRequest(
        @NotBlank(message = "label is required") @Size(max = 40) String label,
        @NotBlank(message = "address is required") @Size(min = 3, max = 255) String address,
        @NotNull(message = "latitude is required")
        @DecimalMin(value = "-90.0", message = "latitude must be between -90 and 90")
        @DecimalMax(value = "90.0", message = "latitude must be between -90 and 90") Double latitude,
        @NotNull(message = "longitude is required")
        @DecimalMin(value = "-180.0", message = "longitude must be between -180 and 180")
        @DecimalMax(value = "180.0", message = "longitude must be between -180 and 180") Double longitude
) {
}
