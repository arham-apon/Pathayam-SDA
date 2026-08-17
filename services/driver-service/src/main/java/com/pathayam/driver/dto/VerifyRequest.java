package com.pathayam.driver.dto;

import jakarta.validation.constraints.NotBlank;

public record VerifyRequest(
        @NotBlank(message = "status is required") String status,
        String reason
) {
}
