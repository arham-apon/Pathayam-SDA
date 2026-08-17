package com.pathayam.driver.service;

import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.dto.DriverProfileRequest;
import com.pathayam.driver.dto.DriverProfileResponse;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.web.ConflictException;
import com.pathayam.driver.web.NotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Service
public class DriverService {

    private final DriverRepository driverRepository;

    public DriverService(DriverRepository driverRepository) {
        this.driverRepository = driverRepository;
    }

    @Transactional
    public boolean upsertProfile(UUID driverId, DriverProfileRequest request) {
        try {
            return driverRepository.findById(driverId)
                    .map(existing -> {
                        existing.updateProfile(request.fullName(), request.phone(), request.email(),
                                request.licenseNumber());
                        driverRepository.saveAndFlush(existing);
                        return false;
                    })
                    .orElseGet(() -> {
                        Driver driver = new Driver(driverId, request.fullName(), request.phone(), request.email(),
                                request.licenseNumber());
                        driverRepository.saveAndFlush(driver);
                        return true;
                    });
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("A driver with this license number already exists");
        }
    }

    @Transactional(readOnly = true)
    public DriverProfileResponse getProfile(UUID driverId) {
        Driver driver = driverRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException("Driver profile not found"));
        return toResponse(driver);
    }

    public static DriverProfileResponse toResponse(Driver driver) {
        // Unrated/no-offer drivers show null in the REST profile - never 0.0/0% for a fresh account.
        // The AMQP driver.availability.changed event uses different (non-null, neutral) defaults - see
        // DriverStatusService.buildAvailabilityChangedPayload - because Matching scores on that field directly.
        Double rating = driver.getRatingCount() == 0
                ? null
                : BigDecimal.valueOf(driver.getRatingSum())
                        .divide(BigDecimal.valueOf(driver.getRatingCount()), 2, RoundingMode.HALF_UP)
                        .doubleValue();
        Double acceptanceRate = driver.getOffersReceived() == 0
                ? null
                : BigDecimal.valueOf(driver.getOffersAccepted())
                        .divide(BigDecimal.valueOf(driver.getOffersReceived()), 2, RoundingMode.HALF_UP)
                        .doubleValue();
        return new DriverProfileResponse(
                driver.getId(),
                driver.getFullName(),
                driver.getPhone(),
                driver.getEmail(),
                driver.getLicenseNumber(),
                driver.getVerificationStatus().name(),
                driver.getAvailability().name(),
                rating,
                driver.getRatingCount(),
                acceptanceRate,
                driver.getTotalTrips(),
                driver.getLifetimeEarnings(),
                driver.getCreatedAt()
        );
    }
}
