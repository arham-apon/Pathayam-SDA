package com.pathayam.payment.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record Money(BigDecimal amount, String currency) {

    public Money {
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        currency = "BDT";
    }

    public static Money bdt(BigDecimal x) {
        return new Money(x, "BDT");
    }
}