package com.pathayam.driver.service;

import com.pathayam.driver.domain.Availability;
import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.dto.StatusChangeRequest;
import com.pathayam.driver.messaging.OutboxWriter;
import com.pathayam.driver.messaging.RoutingKeys;
import com.pathayam.driver.messaging.payload.DriverAvailabilityChangedPayload;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.repo.VehicleRepository;
import com.pathayam.driver.util.EnumParsers;
import com.pathayam.driver.web.ConflictException;
import com.pathayam.driver.web.NotFoundException;
import com.pathayam.driver.web.ValidationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Enforces the availability state machine in arham_apon_utsho.md §3.3. */
@Service
public class DriverStatusService {

    private final DriverRepository driverRepository;
    private final VehicleRepository vehicleRepository;
    private final OutboxWriter outboxWriter;
    private final DriverEventPayloadFactory payloadFactory;

    public DriverStatusService(DriverRepository driverRepository, VehicleRepository vehicleRepository,
                                OutboxWriter outboxWriter, DriverEventPayloadFactory payloadFactory) {
        this.driverRepository = driverRepository;
        this.vehicleRepository = vehicleRepository;
        this.outboxWriter = outboxWriter;
        this.payloadFactory = payloadFactory;
    }

    @Transactional
    public void changeStatus(UUID driverId, StatusChangeRequest request) {
        // edge case B29: BUSY is event-driven only, never client-settable - always 400, regardless of current state.
        if ("BUSY".equalsIgnoreCase(request.availability())) {
            throw new ValidationException("availability cannot be set to BUSY directly; it is event-driven only");
        }
        Availability target = EnumParsers.parseAvailability(request.availability());

        Driver driver = driverRepository.findByIdForUpdate(driverId)
                .orElseThrow(() -> new NotFoundException("Driver profile not found"));

        if (target == Availability.AVAILABLE) {
            goAvailable(driver);
        } else {
            goOffline(driver);
        }
    }

    private void goAvailable(Driver driver) {
        if (driver.getAvailability() == Availability.AVAILABLE) {
            return; // idempotent no-op
        }
        if (driver.getAvailability() == Availability.BUSY) {
            throw new ConflictException("Cannot change availability while on an active trip");
        }
        if (!driver.isVerified()) {
            // edge case B26
            throw new ConflictException("Driver is not verified");
        }
        if (vehicleRepository.countByDriverId(driver.getId()) < 1) {
            // edge case B27
            throw new ConflictException("Driver must have at least one vehicle to go available");
        }
        driver.goAvailable();
        driverRepository.save(driver);
        publishAvailabilityChanged(driver);
    }

    private void goOffline(Driver driver) {
        if (driver.getAvailability() == Availability.OFFLINE) {
            return; // idempotent no-op
        }
        if (driver.getAvailability() == Availability.BUSY) {
            // edge case B28: must not be able to strand a rider mid-trip
            throw new ConflictException("Driver cannot go offline while on an active trip");
        }
        driver.goOffline();
        driverRepository.save(driver);
        publishAvailabilityChanged(driver);
    }

    private void publishAvailabilityChanged(Driver driver) {
        DriverAvailabilityChangedPayload payload = payloadFactory.buildAvailabilityChanged(driver);
        outboxWriter.write(RoutingKeys.DRIVER_AVAILABILITY_CHANGED, "driver.availability.changed", driver.getId(),
                payload, UUID.randomUUID());
    }
}
