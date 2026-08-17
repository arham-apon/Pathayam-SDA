package com.pathayam.rider.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class FareEstimatorTest {

    @Test
    void tinyTripReturnsMinimumFare() {
        // edge case B22: a 0.06 km trip must clamp to MINIMUM_FARE = "80.00"
        BigDecimal distance = new BigDecimal("0.060");
        int durationMinutes = FareEstimator.estimatedDurationMinutes(0.060);
        BigDecimal fare = FareEstimator.estimateFare(distance, durationMinutes, FareEstimator.DEFAULT_SURGE);
        assertThat(fare).isEqualByComparingTo(new BigDecimal("80.00"));
        assertThat(fare.scale()).isEqualTo(2);
    }

    @Test
    void knownFareArithmeticMatchesFrozenExample() {
        // edge case B23: 6.482 km -> subtotal 50 + 142.604 + 2*16 = 224.604 -> "224.60"
        BigDecimal distance = new BigDecimal("6.482");
        int durationMinutes = FareEstimator.estimatedDurationMinutes(6.482);
        assertThat(durationMinutes).isEqualTo(16);

        BigDecimal fare = FareEstimator.estimateFare(distance, durationMinutes, FareEstimator.DEFAULT_SURGE);
        assertThat(fare).isEqualByComparingTo(new BigDecimal("224.60"));
        assertThat(fare.toPlainString()).isEqualTo("224.60");
        assertThat(fare.scale()).isEqualTo(2);
    }

    @Test
    void roundingIsHalfUpAtExactlyPointZeroZeroFive() {
        // subtotal = 50 + 0 + 2*25 = 100.00; surge crafted so subtotal*surge = 100.1250000 exactly,
        // a precise half-cent tie that HALF_UP must round away from zero to 100.13 (never truncate to 100.12).
        BigDecimal distance = BigDecimal.ZERO;
        int durationMinutes = 25;
        BigDecimal surge = new BigDecimal("1.00125");
        BigDecimal fare = FareEstimator.estimateFare(distance, durationMinutes, surge);
        assertThat(fare).isEqualByComparingTo(new BigDecimal("100.13"));
    }

    @Test
    void surgeIsAppliedExactlyOnceAtTheEnd() {
        BigDecimal distance = new BigDecimal("10.000");
        int durationMinutes = 30;
        BigDecimal surge = new BigDecimal("2.0");
        BigDecimal subtotal = FareEstimator.BASE_FARE
                .add(FareEstimator.PER_KM.multiply(distance))
                .add(FareEstimator.PER_MINUTE.multiply(BigDecimal.valueOf(durationMinutes)));
        BigDecimal expected = subtotal.multiply(surge).max(FareEstimator.MINIMUM_FARE)
                .setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal actual = FareEstimator.estimateFare(distance, durationMinutes, surge);
        assertThat(actual).isEqualByComparingTo(expected);
    }
}
