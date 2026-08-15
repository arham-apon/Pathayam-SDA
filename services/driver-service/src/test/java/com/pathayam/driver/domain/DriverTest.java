package com.pathayam.driver.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DriverTest {

    private Driver newDriver() {
        return new Driver(UUID.randomUUID(), "Karim", "+8801700000002", "k@test.com", "DL-12345");
    }

    @Test
    void assignTripSetsBusyAndActiveTripId() {
        Driver d = newDriver();
        UUID tripId = UUID.randomUUID();
        d.assignTrip(tripId);
        assertThat(d.getAvailability()).isEqualTo(Availability.BUSY);
        assertThat(d.getActiveTripId()).isEqualTo(tripId);
        assertThat(d.getOffersReceived()).isEqualTo(1);
        assertThat(d.getOffersAccepted()).isEqualTo(1);
    }

    @Test
    void freeFromTripClearsBusyState() {
        Driver d = newDriver();
        d.assignTrip(UUID.randomUUID());
        d.freeFromTrip();
        assertThat(d.getAvailability()).isEqualTo(Availability.AVAILABLE);
        assertThat(d.getActiveTripId()).isNull();
    }

    @Test
    void debitEarningsNeverGoesNegative() {
        // edge case B50
        Driver d = newDriver();
        d.creditEarnings(new BigDecimal("100.00"));
        d.debitEarnings(new BigDecimal("150.00"));
        assertThat(d.getLifetimeEarnings()).isEqualByComparingTo("0.00");
    }

    @Test
    void debitEarningsSubtractsExactlyWhenSufficient() {
        Driver d = newDriver();
        d.creditEarnings(new BigDecimal("200.00"));
        d.debitEarnings(new BigDecimal("50.00"));
        assertThat(d.getLifetimeEarnings()).isEqualByComparingTo("150.00");
    }

    @Test
    void creditEarningsAccumulates() {
        Driver d = newDriver();
        d.creditEarnings(new BigDecimal("10.50"));
        d.creditEarnings(new BigDecimal("5.25"));
        assertThat(d.getLifetimeEarnings()).isEqualByComparingTo("15.75");
    }
}
