package com.pathayam.driver.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GeoUtilsTest {

    @Test
    void knownDhakaPairMatchesReferenceValueTo3DecimalPlaces() {
        // the exact haversine value for this pair is 4.225 km
        double km = GeoUtils.distanceKm(23.780636, 90.419325, 23.750890, 90.393500);
        assertThat(GeoUtils.roundKm(km)).isEqualByComparingTo(new java.math.BigDecimal("4.225"));
    }

    @Test
    void identicalPointsAreZero() {
        assertThat(GeoUtils.distanceKm(23.78, 90.42, 23.78, 90.42)).isEqualTo(0.0);
    }

    @Test
    void boundingBoxNearPoleClampsLonDeltaAndAvoidsNanOrInfinity() {
        // edge case B40: latitude = 89.9 must not produce NaN/Infinity; lonDelta clamped to 180.
        // radiusKm = 20 so centerLat + latDelta genuinely overshoots 90 and exercises the clamp.
        GeoUtils.BoundingBox box = GeoUtils.boundingBox(89.9, 0.0, 20.0);
        assertThat(box.minLon1()).isNotNaN();
        assertThat(box.maxLon1()).isNotNaN();
        assertThat(Double.isInfinite(box.minLon1())).isFalse();
        assertThat(Double.isInfinite(box.maxLon1())).isFalse();
        assertThat(box.maxLat()).isEqualTo(90.0); // clamped at the pole
    }

    @Test
    void boundingBoxNearSouthPoleAlsoClamps() {
        GeoUtils.BoundingBox box = GeoUtils.boundingBox(-89.9, 0.0, 20.0);
        assertThat(box.minLon1()).isNotNaN();
        assertThat(box.minLat()).isEqualTo(-90.0);
    }

    @Test
    void boundingBoxAcrossAntimeridianSplitsIntoTwoRanges() {
        // edge case B41: longitude = 179.9, radiusKm = 20 wraps past 180
        GeoUtils.BoundingBox box = GeoUtils.boundingBox(23.7, 179.9, 20.0);
        assertThat(box.maxLon1()).isEqualTo(180.0);
        assertThat(box.minLon2()).isEqualTo(-180.0);
        // the second range must be enabled (not the always-false disable sentinel)
        assertThat(box.minLon2()).isLessThanOrEqualTo(box.maxLon2());
    }

    @Test
    void boundingBoxWithNoWrapDisablesSecondRange() {
        GeoUtils.BoundingBox box = GeoUtils.boundingBox(23.78, 90.42, 3.0);
        assertThat(box.minLon2()).isGreaterThan(box.maxLon2()); // always-false sentinel
    }
}
