package com.pathayam.rider.service;

import com.pathayam.rider.domain.Rider;
import com.pathayam.rider.dto.RiderProfileRequest;
import com.pathayam.rider.dto.RiderProfileResponse;
import com.pathayam.rider.repo.RiderRepository;
import com.pathayam.rider.web.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Service
public class RiderService {

    private final RiderRepository riderRepository;

    public RiderService(RiderRepository riderRepository) {
        this.riderRepository = riderRepository;
    }

    /** Returns true when a new rider row was created (for the 201 vs 200 distinction). */
    @Transactional
    public boolean upsertProfile(UUID riderId, RiderProfileRequest request) {
        return riderRepository.findById(riderId)
                .map(existing -> {
                    existing.updateProfile(request.fullName(), request.phone(), request.email(),
                            request.homeAddress());
                    riderRepository.save(existing);
                    return false;
                })
                .orElseGet(() -> {
                    Rider rider = new Rider(riderId, request.fullName(), request.phone(), request.email(),
                            request.homeAddress());
                    riderRepository.save(rider);
                    return true;
                });
    }

    @Transactional(readOnly = true)
    public RiderProfileResponse getProfile(UUID riderId) {
        Rider rider = riderRepository.findById(riderId)
                .orElseThrow(() -> new NotFoundException("Rider profile not found"));
        return toResponse(rider);
    }

    public static RiderProfileResponse toResponse(Rider rider) {
        // A rider with no ratings yet must show null, never 0.0 - a fresh account is not a one-star account.
        Double rating = rider.getRatingCount() == 0
                ? null
                : BigDecimal.valueOf(rider.getRatingSum())
                        .divide(BigDecimal.valueOf(rider.getRatingCount()), 2, RoundingMode.HALF_UP)
                        .doubleValue();
        return new RiderProfileResponse(
                rider.getId(),
                rider.getFullName(),
                rider.getPhone(),
                rider.getEmail(),
                rider.getHomeAddress(),
                rating,
                rider.getRatingCount(),
                rider.getTotalTrips(),
                rider.getCreatedAt()
        );
    }
}
