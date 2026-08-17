package com.pathayam.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The fare rules come out of the database, so the table is stubbed and the arithmetic is
 * what is under test: minute rounding, the surge clamp, and the minimum-fare floor.
 *
 * CAR rules used throughout: base 50, per km 22, per minute 2, minimum 80.
 */
class FareCalculatorTest {

    private JdbcTemplate db;
    private FareCalculator calculator;

    private static Map<String, Object> rules(String base, String perKm, String perMinute, String minimum) {
        return Map.of(
                "base_fare", new BigDecimal(base),
                "per_km", new BigDecimal(perKm),
                "per_minute", new BigDecimal(perMinute),
                "minimum_fare", new BigDecimal(minimum));
    }

    private static final Map<String, Object> CAR = rules("50", "22", "2", "80");
    private static final Map<String, Object> BIKE = rules("30", "12", "1", "50");

    @BeforeEach
    void setUp() {
        db = mock(JdbcTemplate.class);
        calculator = new FareCalculator(db);
        when(db.queryForList(anyString(), eq("CAR"))).thenReturn(List.of(CAR));
        when(db.queryForList(anyString(), eq("BIKE"))).thenReturn(List.of(BIKE));
        when(db.queryForMap(anyString())).thenReturn(CAR);
    }

    private BigDecimal fare(String vehicle, String km, int seconds, String surge) {
        return calculator.calculate(vehicle, new BigDecimal(km), seconds, new BigDecimal(surge))
                .amount();
    }

    @Test
    @DisplayName("a plain CAR trip is base + distance + time")
    void plainTrip() {
        // 50 + 22*6.4 + 2*22 = 50 + 140.8 + 44 = 234.80
        assertThat(fare("CAR", "6.4", 22 * 60, "1.0"))
                .isEqualByComparingTo(new BigDecimal("234.80"));
    }

    @ParameterizedTest
    @CsvSource({
            "0,    0",    // no time, no charge
            "1,    1",    // a single second is a whole minute
            "59,   1",
            "60,   1",
            "61,   2",
            "119,  2",
            "120,  2",
            "121,  3",
    })
    @DisplayName("part of a minute is charged as a whole minute, never rounded down")
    void minutesRoundUp(int seconds, int chargedMinutes) {
        BigDecimal withTime = fare("CAR", "0", seconds, "1.0");
        BigDecimal withoutTime = new BigDecimal("50").add(new BigDecimal("2")
                .multiply(BigDecimal.valueOf(chargedMinutes)));
        // The minimum fare of 80 masks small totals, so compare against the floor too.
        assertThat(withTime).isEqualByComparingTo(withoutTime.max(new BigDecimal("80")));
    }

    @ParameterizedTest
    @CsvSource({
            "0.5,  1.0",   // below one is lifted to one — surge never discounts
            "1.0,  1.0",
            "1.5,  1.5",
            "3.0,  3.0",
            "3.5,  3.0",   // above three is capped
            "99,   3.0",
            "-2,   1.0",   // a negative multiplier cannot pay the rider
    })
    @DisplayName("surge is clamped to between one and three times")
    void surgeIsClamped(String requested, String effective) {
        BigDecimal actual = fare("CAR", "10", 20 * 60, requested);
        BigDecimal expected = new BigDecimal("50")
                .add(new BigDecimal("22").multiply(new BigDecimal("10")))
                .add(new BigDecimal("2").multiply(new BigDecimal("20")))
                .multiply(new BigDecimal(effective))
                .setScale(2, java.math.RoundingMode.HALF_UP);
        assertThat(actual).isEqualByComparingTo(expected);
    }

    @Test
    @DisplayName("a trip cheaper than the minimum is charged the minimum")
    void minimumFareFloor() {
        // 50 + 22*0.1 + 2*1 = 54.20, below the CAR minimum of 80.
        assertThat(fare("CAR", "0.1", 30, "1.0")).isEqualByComparingTo(new BigDecimal("80.00"));
    }

    @Test
    @DisplayName("the minimum applies after surge, so a surged short trip is not floored twice")
    void minimumAppliesAfterSurge() {
        // 54.20 * 2 = 108.40, above the minimum, so surge wins.
        assertThat(fare("CAR", "0.1", 30, "2.0")).isEqualByComparingTo(new BigDecimal("108.40"));
    }

    @Test
    @DisplayName("a zero-length trip still costs the minimum, not zero")
    void zeroTrip() {
        assertThat(fare("CAR", "0", 0, "1.0")).isEqualByComparingTo(new BigDecimal("80.00"));
    }

    @Test
    @DisplayName("each vehicle type uses its own rules")
    void perVehicleRules() {
        // BIKE: 30 + 12*5 + 1*15 = 105.00
        assertThat(fare("BIKE", "5", 15 * 60, "1.0")).isEqualByComparingTo(new BigDecimal("105.00"));
        // CAR over the same trip is dearer.
        assertThat(fare("CAR", "5", 15 * 60, "1.0")).isGreaterThan(fare("BIKE", "5", 15 * 60, "1.0"));
    }

    @Test
    @DisplayName("an unknown vehicle type falls back to CAR instead of failing the charge")
    void unknownVehicleFallsBackToCar() {
        when(db.queryForList(anyString(), eq("HELICOPTER"))).thenReturn(List.of());
        assertThat(fare("HELICOPTER", "6.4", 22 * 60, "1.0"))
                .isEqualByComparingTo(fare("CAR", "6.4", 22 * 60, "1.0"));
    }

    @Test
    @DisplayName("the total is two decimals, whatever the multiplication produced")
    void scaleIsAlwaysTwo() {
        assertThat(fare("CAR", "3.333", 100, "1.7").scale()).isEqualTo(2);
        assertThat(fare("CAR", "0.001", 1, "1.01").scale()).isEqualTo(2);
    }

    @Test
    @DisplayName("a long trip does not overflow into a negative or a rounding artefact")
    void longTrip() {
        BigDecimal actual = fare("CAR", "500", 8 * 3600, "3.0");
        // (50 + 11000 + 960) * 3 = 36030.00
        assertThat(actual).isEqualByComparingTo(new BigDecimal("36030.00"));
        assertThat(actual).isPositive();
    }
}
