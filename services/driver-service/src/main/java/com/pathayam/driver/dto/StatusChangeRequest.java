package com.pathayam.driver.dto;

import jakarta.validation.constraints.NotBlank;

public record StatusChangeRequest(
        @NotBlank(message = "availability is required") String availability
) {
}
