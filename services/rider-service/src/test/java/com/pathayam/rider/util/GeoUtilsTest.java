package com.pathayam.rider.util;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class GeoUtilsTest {

    @Test
    void knownDhakaPairMatchesReferenceValueTo3DecimalPlaces() {
        // Gulshan 1 -> Dhanmondi 27. The exact haversine value for this pair is 4.225 km;
        // the "6.482" figure quoted in arham_apon_utsho.md's example JSON is arithmetically
        // wrong and is used elsewhere in these tests only as a self-consistent fixture literal.
        double km = GeoUtils.distanceKm(23.780636, 90.419325, 23.750890, 90.393500);
        assertThat(GeoUtils.roundKm(km)).isEqualByComparingTo(new BigDecimal("4.225"));
    }

    @Test
    void identicalPointsAreZero() {
        assertThat(GeoUtils.distanceKm(23.78, 90.42, 23.78, 90.42)).isEqualTo(0.0);
    }

    @Test
    void antipodalPointsAreAboutHalfEarthCircumference() {
        double km = GeoUtils.distanceKm(0.0, 0.0, 0.0, 180.0);
        // half the circumference of a 6371.0088 km radius sphere
        assertThat(km).isCloseTo(20015.086, org.assertj.core.data.Offset.offset(0.5));
    }

    @Test
    void poleToPoleIsAboutHalfCircumference() {
        double km = GeoUtils.distanceKm(90.0, 0.0, -90.0, 0.0);
        assertThat(km).isCloseTo(20015.086, org.assertj.core.data.Offset.offset(0.5));
    }

    @Test
    void roundKmUsesHalfUpAtThreeDecimals() {
        assertThat(GeoUtils.roundKm(1.2345)).isEqualByComparingTo(new BigDecimal("1.235"));
        assertThat(GeoUtils.roundKm(1.2344)).isEqualByComparingTo(new BigDecimal("1.234"));
    }
}
