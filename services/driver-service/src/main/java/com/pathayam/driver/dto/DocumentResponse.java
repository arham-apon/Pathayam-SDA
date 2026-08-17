package com.pathayam.driver.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record DocumentResponse(
        UUID id,
        String docType,
        String reference,
        String status,
        LocalDate expiresOn,
        Instant uploadedAt,
        Instant reviewedAt
) {
}
