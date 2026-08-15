package com.pathayam.driver.service;

import com.pathayam.driver.config.DriverProperties;
import com.pathayam.driver.domain.Availability;
import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.domain.Vehicle;
import com.pathayam.driver.domain.VehicleType;
import com.pathayam.driver.dto.VehicleRequest;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.repo.VehicleRepository;
import com.pathayam.driver.web.ConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class VehicleServiceTest {

    @Mock
    private VehicleRepository vehicleRepository;
    @Mock
    private DriverRepository driverRepository;

    private VehicleService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        DriverProperties properties = new DriverProperties();
        properties.setMaxVehicles(3);
        service = new VehicleService(vehicleRepository, driverRepository, properties);
        when(vehicleRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private VehicleRequest sampleRequest(String plate) {
        return new VehicleRequest("CAR", "Toyota", "Axio", 2019, plate, "White", 4);
    }

    @Test
    void duplicatePlateIsTranslatedToConflict() {
        // edge case B30
        UUID driverId = UUID.randomUUID();
        when(vehicleRepository.countByDriverId(driverId)).thenReturn(0L);
        when(vehicleRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup plate"));

        assertThatThrownBy(() -> service.create(driverId, sampleRequest("DHA 12-3456")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void fourthVehicleIsRejected() {
        // edge case B34
        UUID driverId = UUID.randomUUID();
        when(vehicleRepository.countByDriverId(driverId)).thenReturn(3L);

        assertThatThrownBy(() -> service.create(driverId, sampleRequest("DHA 99-9999")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void deletingPrimaryVehicleWhileAnotherExistsIsRejected() {
        // edge case B31
        UUID driverId = UUID.randomUUID();
        UUID vehicleId = UUID.randomUUID();
        Vehicle primary = new Vehicle(vehicleId, driverId, VehicleType.CAR, "Toyota", "Axio", (short) 2019,
                "DHA123", "White", (short) 4, true);
        when(vehicleRepository.findByIdAndDriverId(vehicleId, driverId)).thenReturn(Optional.of(primary));
        when(vehicleRepository.countByDriverId(driverId)).thenReturn(2L);

        assertThatThrownBy(() -> service.delete(driverId, vehicleId))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Promote");
    }

    @Test
    void deletingOnlyVehicleWhileNotOfflineIsRejected() {
        // edge case B32
        UUID driverId = UUID.randomUUID();
        UUID vehicleId = UUID.randomUUID();
        Vehicle only = new Vehicle(vehicleId, driverId, VehicleType.CAR, "Toyota", "Axio", (short) 2019,
                "DHA124", "White", (short) 4, true);
        Driver driver = new Driver(driverId, "Karim", "+880171", "k@test.com", "DL-1");
        driver.verify(com.pathayam.driver.domain.VerificationStatus.VERIFIED);
        driver.goAvailable();

        when(vehicleRepository.findByIdAndDriverId(vehicleId, driverId)).thenReturn(Optional.of(only));
        when(vehicleRepository.countByDriverId(driverId)).thenReturn(1L);
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        assertThatThrownBy(() -> service.delete(driverId, vehicleId))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void deletingOnlyVehicleWhileOfflineSucceeds() {
        UUID driverId = UUID.randomUUID();
        UUID vehicleId = UUID.randomUUID();
        Vehicle only = new Vehicle(vehicleId, driverId, VehicleType.CAR, "Toyota", "Axio", (short) 2019,
                "DHA125", "White", (short) 4, true);
        Driver driver = new Driver(driverId, "Karim", "+880171", "k@test.com", "DL-1");

        when(vehicleRepository.findByIdAndDriverId(vehicleId, driverId)).thenReturn(Optional.of(only));
        when(vehicleRepository.countByDriverId(driverId)).thenReturn(1L);
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        service.delete(driverId, vehicleId);
        // no exception - success
    }
}
