package com.pathayam.rider.dto;

import jakarta.validation.constraints.*;

public record RideRequestCreateRequest(
        @NotNull(message = "pickupLatitude is required")
        @DecimalMin(value = "-90.0", message = "pickupLatitude must be between -90 and 90")
        @DecimalMax(value = "90.0", message = "pickupLatitude must be between -90 and 90") Double pickupLatitude,
        @NotNull(message = "pickupLongitude is required")
        @DecimalMin(value = "-180.0", message = "pickupLongitude must be between -180 and 180")
        @DecimalMax(value = "180.0", message = "pickupLongitude must be between -180 and 180") Double pickupLongitude,
        @NotBlank(message = "pickupAddress is required") @Size(min = 3, max = 255) String pickupAddress,
        @NotNull(message = "dropoffLatitude is required")
        @DecimalMin(value = "-90.0", message = "dropoffLatitude must be between -90 and 90")
        @DecimalMax(value = "90.0", message = "dropoffLatitude must be between -90 and 90") Double dropoffLatitude,
        @NotNull(message = "dropoffLongitude is required")
        @DecimalMin(value = "-180.0", message = "dropoffLongitude must be between -180 and 180")
        @DecimalMax(value = "180.0", message = "dropoffLongitude must be between -180 and 180") Double dropoffLongitude,
        @NotBlank(message = "dropoffAddress is required") @Size(min = 3, max = 255) String dropoffAddress,
        @NotBlank(message = "vehicleType is required") String vehicleType
) {
}
