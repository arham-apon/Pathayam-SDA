package com.pathayam.matching.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Candidate search filters a bounding box by exact haversine, so this function decides
 * which drivers are offered a ride at all.
 */
class GeoTest {

    @Test
    @DisplayName("the same point is zero")
    void samePointIsZero() {
        assertThat(Geo.distanceKm(23.78, 90.40, 23.78, 90.40)).isZero();
    }

    @Test
    @DisplayName("one degree of latitude is about 111 km, which is what the bounding box assumes")
    void latitudeDegreeMatchesTheBoxConstant() {
        // MatchingService widens the box by radius/111.32 degrees of latitude.
        assertThat(Geo.distanceKm(23.78, 90.40, 24.78, 90.40)).isCloseTo(111.19, within(0.5));
    }

    @Test
    @DisplayName("a driver three km away measures three km, so the radius filter is honest")
    void radiusFilterIsAccurate() {
        double threeKmNorth = 23.78 + 3 / 111.32;
        assertThat(Geo.distanceKm(23.78, 90.40, threeKmNorth, 90.40))
                .isCloseTo(3.0, within(0.05));
    }

    @Test
    @DisplayName("the longitude box is wider than the latitude box at Dhaka's latitude")
    void longitudeBoxIsWider() {
        // At 23.78 N a degree of longitude is about cos(23.78) = 0.915 of a degree of
        // latitude, which is why the box divides by 111.32·cos(lat).
        double perLatDegree = Geo.distanceKm(23.78, 90.40, 24.78, 90.40);
        double perLonDegree = Geo.distanceKm(23.78, 90.40, 23.78, 91.40);
        assertThat(perLonDegree / perLatDegree).isCloseTo(0.915, within(0.01));
    }

    @Test
    @DisplayName("distance is symmetric, so ranking cannot depend on argument order")
    void symmetric() {
        assertThat(Geo.distanceKm(23.79, 90.41, 23.75, 90.39))
                .isEqualTo(Geo.distanceKm(23.75, 90.39, 23.79, 90.41));
    }

    @Test
    @DisplayName("a far-away driver is a large number, never NaN or negative")
    void farAwayIsFinite() {
        // Dhaka to Sydney, great-circle, about 9 075 km.
        double km = Geo.distanceKm(23.78, 90.40, -33.87, 151.21);
        assertThat(km).isCloseTo(9075.0, within(15.0));
        assertThat(Double.isNaN(km)).isFalse();
    }

    @Test
    @DisplayName("antipodal points do not go NaN through a floating-point sqrt of a negative")
    void antipodalIsStable() {
        assertThat(Geo.distanceKm(0, 0, 0, 180)).isCloseTo(20015.0, within(5.0));
        assertThat(Double.isNaN(Geo.distanceKm(90, 0, -90, 0))).isFalse();
    }
}
