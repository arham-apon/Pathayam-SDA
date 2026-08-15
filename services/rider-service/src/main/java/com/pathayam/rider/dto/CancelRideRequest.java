package com.pathayam.rider.dto;

import jakarta.validation.constraints.NotBlank;

public record CancelRideRequest(
        @NotBlank(message = "reason is required") String reason
) {
}
