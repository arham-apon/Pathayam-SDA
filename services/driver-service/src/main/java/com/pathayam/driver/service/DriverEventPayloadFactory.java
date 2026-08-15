package com.pathayam.driver.service;

import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.messaging.payload.DriverAvailabilityChangedPayload;
import com.pathayam.driver.repo.VehicleRepository;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

/**
 * Builds the driver.availability.changed payload. Unlike the REST profile
 * response, this event always carries a numeric rating and acceptanceRate -
 * Matching scores candidates directly on these fields, and a 0.0 would
 * permanently blacklist every brand-new driver, so an unrated driver
 * publishes the neutral prior 4.5 / 1.0 rather than 0.0 or null (edge cases
 * B48, B49).
 */
@Component
public class DriverEventPayloadFactory {

    private static final double NEUTRAL_RATING = 4.5;
    private static final double NEUTRAL_ACCEPTANCE_RATE = 1.0;

    private final VehicleRepository vehicleRepository;

    public DriverEventPayloadFactory(VehicleRepository vehicleRepository) {
        this.vehicleRepository = vehicleRepository;
    }

    public DriverAvailabilityChangedPayload buildAvailabilityChanged(Driver driver) {
        String vehicleType = vehicleRepository.findByDriverIdAndPrimaryTrue(driver.getId())
                .map(v -> v.getVehicleType().name())
                .orElse(null);

        double rating = driver.getRatingCount() == 0
                ? NEUTRAL_RATING
                : BigDecimal.valueOf(driver.getRatingSum())
                        .divide(BigDecimal.valueOf(driver.getRatingCount()), 2, RoundingMode.HALF_UP)
                        .doubleValue();
        double acceptanceRate = driver.getOffersReceived() == 0
                ? NEUTRAL_ACCEPTANCE_RATE
                : BigDecimal.valueOf(driver.getOffersAccepted())
                        .divide(BigDecimal.valueOf(driver.getOffersReceived()), 2, RoundingMode.HALF_UP)
                        .doubleValue();

        return new DriverAvailabilityChangedPayload(driver.getId(), driver.getAvailability().name(), vehicleType,
                rating, acceptanceRate, Instant.now());
    }
}
