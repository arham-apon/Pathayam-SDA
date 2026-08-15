package com.pathayam.rider.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RiderProfileRequest(
        @NotBlank(message = "fullName is required") @Size(max = 120) String fullName,
        @NotBlank(message = "phone is required") @Size(max = 20) String phone,
        @NotBlank(message = "email is required") @Email @Size(max = 254) String email,
        @Size(max = 255) String homeAddress
) {
}
