package com.pathayam.driver.dto;

import jakarta.validation.constraints.*;

public record VehicleRequest(
        @NotBlank(message = "vehicleType is required") String vehicleType,
        @NotBlank(message = "make is required") @Size(max = 40) String make,
        @NotBlank(message = "model is required") @Size(max = 40) String model,
        @NotNull(message = "year is required") @Min(1990) @Max(2100) Integer year,
        @NotBlank(message = "plateNumber is required") @Size(max = 20) String plateNumber,
        @Size(max = 24) String colour,
        @Min(1) @Max(8) Integer seats
) {
}
