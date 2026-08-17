package com.pathayam.rider.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Frozen fare constants from CONTRACTS.md §3 / arham_apon_utsho.md §1.4.
 * This is an advisory pre-request estimate only; Payment Service (package C)
 * computes the binding fare at trip completion from actual distance and
 * duration. Duplicating the formula here is deliberate - it keeps Rider
 * Service independent of package C.
 */
public final class FareEstimator {

    public static final BigDecimal BASE_FARE = new BigDecimal("50.00");
    public static final BigDecimal PER_KM = new BigDecimal("22.00");
    public static final BigDecimal PER_MINUTE = new BigDecimal("2.00");
    public static final BigDecimal MINIMUM_FARE = new BigDecimal("80.00");
    public static final BigDecimal DEFAULT_SURGE = BigDecimal.ONE;

    /** Fixed 25 km/h city-average assumption used only for the advisory duration estimate. */
    private static final double ASSUMED_CITY_SPEED_KMH = 25.0;

    private FareEstimator() {
    }

    public static int estimatedDurationMinutes(double distanceKm) {
        return (int) Math.ceil(distanceKm / ASSUMED_CITY_SPEED_KMH * 60.0);
    }

    /**
     * subtotal = BASE_FARE + (PER_KM x distanceKm) + (PER_MINUTE x durationMinutes)
     * total    = max(MINIMUM_FARE, round(subtotal x surge, 2))   -- HALF_UP, once, at the end
     */
    public static BigDecimal estimateFare(BigDecimal distanceKm, int durationMinutes, BigDecimal surgeMultiplier) {
        BigDecimal subtotal = BASE_FARE
                .add(PER_KM.multiply(distanceKm))
                .add(PER_MINUTE.multiply(BigDecimal.valueOf(durationMinutes)));
        BigDecimal total = subtotal.multiply(surgeMultiplier).setScale(2, RoundingMode.HALF_UP);
        return total.max(MINIMUM_FARE).setScale(2, RoundingMode.HALF_UP);
    }
}
