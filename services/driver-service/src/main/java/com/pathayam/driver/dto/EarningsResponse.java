package com.pathayam.driver.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record EarningsResponse(
        LocalDate from,
        LocalDate to,
        long tripCount,
        BigDecimal grossFare,
        BigDecimal earnings,
        String currency
) {
}
