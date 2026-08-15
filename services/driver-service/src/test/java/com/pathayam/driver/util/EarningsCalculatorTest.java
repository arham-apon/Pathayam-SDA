package com.pathayam.driver.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class EarningsCalculatorTest {

    @Test
    void eightyTwentySplitRoundsHalfUp() {
        BigDecimal fare = new BigDecimal("244.60");
        BigDecimal earnings = EarningsCalculator.driverEarnings(fare, new BigDecimal("0.80"));
        assertThat(earnings).isEqualByComparingTo("195.68");
        assertThat(earnings.scale()).isEqualTo(2);
    }

    @Test
    void halfUpAtExactTieRoundsUp() {
        // 100.005 * 1.00 style tie: craft fare/share so the product lands exactly on a half-cent
        BigDecimal fare = new BigDecimal("100.00");
        BigDecimal share = new BigDecimal("0.12345"); // 100 * 0.12345 = 12.345 -> rounds to 12.35 (half-up on 5)
        assertThat(EarningsCalculator.driverEarnings(fare, share)).isEqualByComparingTo("12.35");
    }
}
