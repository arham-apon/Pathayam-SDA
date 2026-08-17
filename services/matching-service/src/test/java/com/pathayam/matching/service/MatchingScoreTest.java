package com.pathayam.matching.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The score decides which driver gets the offer. It is a pure function of distance,
 * rating and acceptance rate, so it is tested as one — no database, no Spring.
 *
 * score = 0.60·(1 − min(d,r)/r) + 0.25·((rating − 1)/4) + 0.15·acceptance
 */
class MatchingScoreTest {

    private MatchingService service;

    @BeforeEach
    void setUp() {
        service = new MatchingService(null, null, null, null);
        service.weightDistance = 0.60;
        service.weightRating = 0.25;
        service.weightAcceptance = 0.15;
    }

    private static Map<String, Object> driver(Double rating, Double acceptance) {
        Map<String, Object> m = new HashMap<>();
        m.put("rating", rating);
        m.put("acceptance_rate", acceptance);
        return m;
    }

    @Test
    @DisplayName("the perfect driver — at the pickup point, five stars, always accepts — scores one")
    void perfectDriver() {
        assertThat(service.score(0, 3, driver(5.0, 1.0))).isCloseTo(1.0, within(1e-9));
    }

    @Test
    @DisplayName("the worst driver — at the radius edge, one star, never accepts — scores zero")
    void worstDriver() {
        assertThat(service.score(3, 3, driver(1.0, 0.0))).isCloseTo(0.0, within(1e-9));
    }

    @Test
    @DisplayName("the three weights add up to the whole score and nothing else contributes")
    void weightsAreTheWholeScore() {
        double distanceOnly = service.score(0, 3, driver(1.0, 0.0));
        double ratingOnly = service.score(3, 3, driver(5.0, 0.0));
        double acceptanceOnly = service.score(3, 3, driver(1.0, 1.0));
        assertThat(distanceOnly).isCloseTo(0.60, within(1e-9));
        assertThat(ratingOnly).isCloseTo(0.25, within(1e-9));
        assertThat(acceptanceOnly).isCloseTo(0.15, within(1e-9));
        assertThat(distanceOnly + ratingOnly + acceptanceOnly).isCloseTo(1.0, within(1e-9));
    }

    @Test
    @DisplayName("distance dominates — a nearer three-star beats a distant five-star")
    void distanceDominates() {
        double near = service.score(0.2, 3, driver(3.0, 0.5));
        double far = service.score(2.8, 3, driver(5.0, 1.0));
        assertThat(near).isGreaterThan(far);
    }

    @ParameterizedTest
    @CsvSource({"0, 0.60", "0.75, 0.45", "1.5, 0.30", "2.25, 0.15", "3, 0.00"})
    @DisplayName("the distance term falls off linearly to the radius")
    void distanceTermIsLinear(double distance, double expected) {
        assertThat(service.score(distance, 3, driver(1.0, 0.0)))
                .isCloseTo(expected, within(1e-9));
    }

    @Test
    @DisplayName("a driver beyond the radius scores the same as one exactly at it, never negative")
    void distanceIsClampedAtTheRadius() {
        double atEdge = service.score(3, 3, driver(4.0, 0.8));
        assertThat(service.score(5, 3, driver(4.0, 0.8))).isEqualTo(atEdge);
        assertThat(service.score(1000, 3, driver(1.0, 0.0))).isNotNegative();
    }

    @Test
    @DisplayName("a driver with no rating yet is treated as 4.5, not as zero")
    void missingRatingDefaults() {
        assertThat(service.score(1, 3, driver(null, 1.0)))
                .isEqualTo(service.score(1, 3, driver(4.5, 1.0)));
    }

    @Test
    @DisplayName("a driver with no acceptance history yet is treated as perfect, not as zero")
    void missingAcceptanceDefaults() {
        assertThat(service.score(1, 3, driver(4.0, null)))
                .isEqualTo(service.score(1, 3, driver(4.0, 1.0)));
    }

    @Test
    @DisplayName("a brand-new driver is not scored out of every match")
    void brandNewDriverIsCompetitive() {
        Map<String, Object> fresh = new HashMap<>();  // neither column set yet
        double newDriver = service.score(0.5, 3, fresh);
        double establishedButFurther = service.score(2.5, 3, driver(5.0, 1.0));
        assertThat(newDriver).isGreaterThan(establishedButFurther);
    }

    @Test
    @DisplayName("the score rises with rating and with acceptance, all else equal")
    void monotonic() {
        assertThat(service.score(1, 3, driver(5.0, 0.5)))
                .isGreaterThan(service.score(1, 3, driver(4.0, 0.5)));
        assertThat(service.score(1, 3, driver(4.0, 0.9)))
                .isGreaterThan(service.score(1, 3, driver(4.0, 0.4)));
    }

    @Test
    @DisplayName("a wider retry radius does not by itself change the ranking of two drivers")
    void radiusDoesNotFlipTheOrder() {
        Map<String, Object> a = driver(4.8, 0.9);
        Map<String, Object> b = driver(4.0, 0.6);
        for (double radius : new double[] {3, 5, 8}) {
            assertThat(service.score(1.0, radius, a))
                    .as("radius %s", radius)
                    .isGreaterThan(service.score(2.0, radius, b));
        }
    }

    @Test
    @DisplayName("the score stays inside zero and one for every plausible driver")
    void boundedForRealisticInput() {
        for (double d = 0; d <= 8; d += 0.5) {
            for (double rating = 1; rating <= 5; rating += 0.5) {
                for (double acc = 0; acc <= 1; acc += 0.25) {
                    double s = service.score(d, 8, driver(rating, acc));
                    assertThat(s).as("d=%s rating=%s acc=%s", d, rating, acc).isBetween(0.0, 1.0);
                }
            }
        }
    }
}
