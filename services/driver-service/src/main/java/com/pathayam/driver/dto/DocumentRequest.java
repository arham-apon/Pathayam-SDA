package com.pathayam.driver.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record DocumentRequest(
        @NotBlank(message = "docType is required") String docType,
        @NotBlank(message = "reference is required") @Size(max = 120) String reference,
        LocalDate expiresOn
) {
}
