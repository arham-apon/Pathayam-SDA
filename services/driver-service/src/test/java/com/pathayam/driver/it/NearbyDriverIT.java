package com.pathayam.driver.it;

import com.pathayam.driver.domain.*;
import com.pathayam.driver.repo.DriverLocationRepository;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.repo.VehicleRepository;
import com.pathayam.driver.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Seeds real drivers/locations and exercises the raw bounding-box SQL query
 * end to end, including the 60-second freshness filter (edge case B42).
 */
class NearbyDriverIT extends AbstractIntegrationTest {

    @Autowired
    private DriverRepository driverRepository;
    @Autowired
    private VehicleRepository vehicleRepository;
    @Autowired
    private DriverLocationRepository driverLocationRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void staleDriverIsExcludedFromNearbyResults() {
        UUID freshDriverId = seedAvailableDriver(23.781, 90.420, Instant.now());
        UUID staleDriverId = seedAvailableDriver(23.782, 90.421, Instant.now().minusSeconds(180));

        List<DriverLocationRepository.NearbyRow> rows = driverLocationRepository.findNearbyCandidates(
                23.77, 23.79, 90.41, 90.43, 1.0, -1.0, null);

        assertThat(rows).extracting(DriverLocationRepository.NearbyRow::getDriver_id)
                .contains(freshDriverId)
                .doesNotContain(staleDriverId);
    }

    private UUID seedAvailableDriver(double lat, double lon, Instant recordedAt) {
        UUID driverId = UUID.randomUUID();
        Driver driver = new Driver(driverId, "Karim", "+880171", "k" + driverId + "@test.com",
                "DL-" + driverId.toString().substring(0, 8));
        driver.verify(VerificationStatus.VERIFIED);
        driver.goAvailable();
        driverRepository.saveAndFlush(driver);

        Vehicle vehicle = new Vehicle(UUID.randomUUID(), driverId, VehicleType.CAR, "Toyota", "Axio", (short) 2019,
                "PLATE-" + driverId.toString().substring(0, 8), "White", (short) 4, true);
        vehicleRepository.saveAndFlush(vehicle);

        DriverLocation location = new DriverLocation(driverId, lat, lon, 90.0, 20.0, recordedAt);
        driverLocationRepository.saveAndFlush(location);
        // recorded_at is overwritten to "now" by JPA's @Column default only on insert via entity constructor
        // logic that uses Instant.now() for updated_at, not recorded_at, so this direct update keeps our
        // deliberately-stale timestamp exact for the freshness filter.
        jdbcTemplate.update("update driver_locations set recorded_at = ? where driver_id = ?",
                java.sql.Timestamp.from(recordedAt), driverId);

        return driverId;
    }
}
