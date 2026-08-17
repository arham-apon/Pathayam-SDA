package com.pathayam.trip.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Route distance is what the fare is charged on, so the haversine is pinned against
 * known Dhaka distances rather than only against itself.
 */
class GeoTest {

    // Gulshan 2 Circle and Banani 11, about 2.1 km apart on the ground.
    private static final double GULSHAN_LAT = 23.7925;
    private static final double GULSHAN_LON = 90.4078;
    private static final double BANANI_LAT = 23.7936;
    private static final double BANANI_LON = 90.4043;

    @Test
    @DisplayName("the same point is zero, not a rounding artefact")
    void samePointIsZero() {
        assertThat(Geo.distanceKm(23.78, 90.40, 23.78, 90.40)).isZero();
    }

    @Test
    @DisplayName("a short Dhaka hop measures in hundreds of metres")
    void shortHop() {
        double km = Geo.distanceKm(GULSHAN_LAT, GULSHAN_LON, BANANI_LAT, BANANI_LON);
        assertThat(km).isBetween(0.3, 0.5);
    }

    @Test
    @DisplayName("one degree of latitude is about 111 km anywhere on the globe")
    void oneDegreeOfLatitude() {
        assertThat(Geo.distanceKm(0, 90, 1, 90)).isCloseTo(111.19, within(0.5));
        assertThat(Geo.distanceKm(23, 90, 24, 90)).isCloseTo(111.19, within(0.5));
    }

    @Test
    @DisplayName("a degree of longitude shrinks towards the poles")
    void longitudeShrinksWithLatitude() {
        double atEquator = Geo.distanceKm(0, 0, 0, 1);
        double atDhaka = Geo.distanceKm(23.78, 90, 23.78, 91);
        double atSixty = Geo.distanceKm(60, 0, 60, 1);
        assertThat(atEquator).isGreaterThan(atDhaka);
        assertThat(atDhaka).isGreaterThan(atSixty);
        assertThat(atSixty).isCloseTo(atEquator / 2, within(1.0));
    }

    @Test
    @DisplayName("distance is symmetric, so a route measures the same driven either way")
    void symmetric() {
        double there = Geo.distanceKm(GULSHAN_LAT, GULSHAN_LON, BANANI_LAT, BANANI_LON);
        double back = Geo.distanceKm(BANANI_LAT, BANANI_LON, GULSHAN_LAT, GULSHAN_LON);
        assertThat(there).isEqualTo(back);
    }

    @Test
    @DisplayName("antipodal points are half the circumference, not NaN")
    void antipodal() {
        assertThat(Geo.distanceKm(0, 0, 0, 180)).isCloseTo(20015.0, within(5.0));
        assertThat(Geo.distanceKm(90, 0, -90, 0)).isCloseTo(20015.0, within(5.0));
    }

    @Test
    @DisplayName("crossing the antimeridian is a short hop, not a trip round the world")
    void antimeridian() {
        assertThat(Geo.distanceKm(0, 179.99, 0, -179.99)).isLessThan(3.0);
    }

    @Test
    @DisplayName("the km alias TripService calls is the same function")
    void aliasAgrees() {
        assertThat(Geo.km(GULSHAN_LAT, GULSHAN_LON, BANANI_LAT, BANANI_LON))
                .isEqualTo(Geo.distanceKm(GULSHAN_LAT, GULSHAN_LON, BANANI_LAT, BANANI_LON));
    }

    @Test
    @DisplayName("a metre of GPS jitter never accumulates into a kilometre of fare")
    void jitterStaysSmall() {
        assertThat(Geo.distanceKm(23.780000, 90.400000, 23.780009, 90.400009))
                .isLessThan(0.002);
    }
}
