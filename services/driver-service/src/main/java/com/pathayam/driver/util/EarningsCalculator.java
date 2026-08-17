package com.pathayam.driver.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** driver_earnings = round(fare x earningsShare, 2), HALF_UP. The 0.80 split lives in configuration, not here. */
public final class EarningsCalculator {

    private EarningsCalculator() {
    }

    public static BigDecimal driverEarnings(BigDecimal fare, BigDecimal earningsShare) {
        return fare.multiply(earningsShare).setScale(2, RoundingMode.HALF_UP);
    }
}
