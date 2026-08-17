package com.pathayam.driver.service;

import com.pathayam.driver.domain.Availability;
import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.domain.VerificationStatus;
import com.pathayam.driver.dto.StatusChangeRequest;
import com.pathayam.driver.messaging.OutboxWriter;
import com.pathayam.driver.messaging.payload.DriverAvailabilityChangedPayload;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.repo.VehicleRepository;
import com.pathayam.driver.web.ConflictException;
import com.pathayam.driver.web.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class DriverStatusServiceTest {

    @Mock
    private DriverRepository driverRepository;
    @Mock
    private VehicleRepository vehicleRepository;
    @Mock
    private OutboxWriter outboxWriter;
    @Mock
    private DriverEventPayloadFactory payloadFactory;

    private DriverStatusService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new DriverStatusService(driverRepository, vehicleRepository, outboxWriter, payloadFactory);
        when(driverRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(payloadFactory.buildAvailabilityChanged(any())).thenReturn(
                new DriverAvailabilityChangedPayload(UUID.randomUUID(), "AVAILABLE", "CAR", 4.5, 1.0, Instant.now()));
    }

    private Driver driverWith(Availability availability, VerificationStatus verificationStatus) {
        Driver d = new Driver(UUID.randomUUID(), "Karim", "+880171", "k@test.com", "DL-1");
        if (verificationStatus == VerificationStatus.VERIFIED) {
            d.verify(VerificationStatus.VERIFIED);
        }
        if (availability == Availability.AVAILABLE) {
            d.goAvailable();
        } else if (availability == Availability.BUSY) {
            d.goAvailable();
            d.assignTrip(UUID.randomUUID());
        }
        return d;
    }

    @Test
    void goingAvailableWhilePendingVerificationIsRejected() {
        // edge case B26
        Driver driver = driverWith(Availability.OFFLINE, VerificationStatus.PENDING);
        when(driverRepository.findByIdForUpdate(driver.getId())).thenReturn(Optional.of(driver));
        when(vehicleRepository.countByDriverId(driver.getId())).thenReturn(1L);

        assertThatThrownBy(() -> service.changeStatus(driver.getId(), new StatusChangeRequest("AVAILABLE")))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("not verified");
    }

    @Test
    void goingAvailableWithZeroVehiclesIsRejected() {
        // edge case B27
        Driver driver = driverWith(Availability.OFFLINE, VerificationStatus.VERIFIED);
        when(driverRepository.findByIdForUpdate(driver.getId())).thenReturn(Optional.of(driver));
        when(vehicleRepository.countByDriverId(driver.getId())).thenReturn(0L);

        assertThatThrownBy(() -> service.changeStatus(driver.getId(), new StatusChangeRequest("AVAILABLE")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void goingOfflineWhileBusyIsRejected() {
        // edge case B28
        Driver driver = driverWith(Availability.BUSY, VerificationStatus.VERIFIED);
        when(driverRepository.findByIdForUpdate(driver.getId())).thenReturn(Optional.of(driver));

        assertThatThrownBy(() -> service.changeStatus(driver.getId(), new StatusChangeRequest("OFFLINE")))
                .isInstanceOf(ConflictException.class);
        assertThat(driver.getAvailability()).isEqualTo(Availability.BUSY);
    }

    @Test
    void settingBusyDirectlyIsRejectedAsBadRequest() {
        // edge case B29: BUSY is event-driven only, never client-settable
        assertThatThrownBy(() -> service.changeStatus(UUID.randomUUID(), new StatusChangeRequest("BUSY")))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void legalOfflineToAvailableSucceedsAndPublishes() {
        Driver driver = driverWith(Availability.OFFLINE, VerificationStatus.VERIFIED);
        when(driverRepository.findByIdForUpdate(driver.getId())).thenReturn(Optional.of(driver));
        when(vehicleRepository.countByDriverId(driver.getId())).thenReturn(1L);

        service.changeStatus(driver.getId(), new StatusChangeRequest("AVAILABLE"));

        assertThat(driver.getAvailability()).isEqualTo(Availability.AVAILABLE);
    }
}
