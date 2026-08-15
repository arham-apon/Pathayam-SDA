package com.pathayam.driver.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DriverProfileRequest(
        @NotBlank(message = "fullName is required") @Size(max = 120) String fullName,
        @NotBlank(message = "phone is required") @Size(max = 20) String phone,
        @NotBlank(message = "email is required") @Email @Size(max = 254) String email,
        @NotBlank(message = "licenseNumber is required") @Size(min = 4, max = 40) String licenseNumber
) {
}
