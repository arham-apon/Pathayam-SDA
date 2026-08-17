package com.pathayam.driver.service;

import com.pathayam.driver.config.DriverProperties;
import com.pathayam.driver.domain.Availability;
import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.domain.Vehicle;
import com.pathayam.driver.domain.VehicleType;
import com.pathayam.driver.dto.VehicleRequest;
import com.pathayam.driver.dto.VehicleResponse;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.repo.VehicleRepository;
import com.pathayam.driver.util.EnumParsers;
import com.pathayam.driver.web.ConflictException;
import com.pathayam.driver.web.NotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class VehicleService {

    private final VehicleRepository vehicleRepository;
    private final DriverRepository driverRepository;
    private final DriverProperties driverProperties;

    public VehicleService(VehicleRepository vehicleRepository, DriverRepository driverRepository,
                           DriverProperties driverProperties) {
        this.vehicleRepository = vehicleRepository;
        this.driverRepository = driverRepository;
        this.driverProperties = driverProperties;
    }

    @Transactional
    public VehicleResponse create(UUID driverId, VehicleRequest request) {
        VehicleType vehicleType = EnumParsers.parseVehicleType(request.vehicleType());

        long existing = vehicleRepository.countByDriverId(driverId);
        if (existing >= driverProperties.getMaxVehicles()) {
            // edge case B34
            throw new ConflictException("Maximum of " + driverProperties.getMaxVehicles() + " vehicles reached");
        }

        boolean makePrimary = existing == 0;
        short seats = request.seats() != null ? request.seats().shortValue() : 4;
        Vehicle vehicle = new Vehicle(UUID.randomUUID(), driverId, vehicleType, request.make(), request.model(),
                request.year().shortValue(), request.plateNumber(), request.colour(), seats, makePrimary);

        try {
            vehicleRepository.saveAndFlush(vehicle);
        } catch (DataIntegrityViolationException e) {
            // edge case B30: normalised unique index on upper(replace(plate_number,' ',''))
            throw new ConflictException("A vehicle with this plate number already exists");
        }
        return toResponse(vehicle);
    }

    @Transactional(readOnly = true)
    public List<VehicleResponse> list(UUID driverId) {
        return vehicleRepository.findByDriverIdOrderByCreatedAtAsc(driverId).stream()
                .map(VehicleService::toResponse)
                .toList();
    }

    @Transactional
    public VehicleResponse makePrimary(UUID driverId, UUID vehicleId) {
        Vehicle target = vehicleRepository.findByIdAndDriverId(vehicleId, driverId)
                .orElseThrow(() -> new NotFoundException("Vehicle not found"));
        if (target.isPrimary()) {
            return toResponse(target);
        }
        // Clear the previous primary in the same transaction, or the partial unique index rejects the new one
        // (edge case B33).
        vehicleRepository.findByDriverIdAndPrimaryTrue(driverId).ifPresent(old -> {
            old.clearPrimary();
            vehicleRepository.saveAndFlush(old);
        });
        target.makePrimary();
        vehicleRepository.save(target);
        return toResponse(target);
    }

    @Transactional
    public void delete(UUID driverId, UUID vehicleId) {
        Vehicle vehicle = vehicleRepository.findByIdAndDriverId(vehicleId, driverId)
                .orElseThrow(() -> new NotFoundException("Vehicle not found"));
        long count = vehicleRepository.countByDriverId(driverId);

        if (vehicle.isPrimary() && count > 1) {
            // edge case B31
            throw new ConflictException("Promote another vehicle first");
        }
        if (count == 1) {
            Driver driver = driverRepository.findById(driverId)
                    .orElseThrow(() -> new NotFoundException("Driver profile not found"));
            if (driver.getAvailability() != Availability.OFFLINE) {
                // edge case B32
                throw new ConflictException("Cannot delete your only vehicle while not OFFLINE");
            }
        }
        vehicleRepository.delete(vehicle);
    }

    private static VehicleResponse toResponse(Vehicle v) {
        return new VehicleResponse(v.getId(), v.getVehicleType().name(), v.getMake(), v.getModel(), v.getYear(),
                v.getPlateNumber(), v.getColour(), v.getSeats(), v.isPrimary(), v.getCreatedAt());
    }
}
