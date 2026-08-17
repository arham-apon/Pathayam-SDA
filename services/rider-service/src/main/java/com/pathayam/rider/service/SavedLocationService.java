package com.pathayam.rider.service;

import com.pathayam.rider.config.RiderProperties;
import com.pathayam.rider.domain.SavedLocation;
import com.pathayam.rider.dto.SavedLocationRequest;
import com.pathayam.rider.dto.SavedLocationResponse;
import com.pathayam.rider.repo.SavedLocationRepository;
import com.pathayam.rider.web.ConflictException;
import com.pathayam.rider.web.NotFoundException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class SavedLocationService {

    private final SavedLocationRepository savedLocationRepository;
    private final RiderProperties riderProperties;

    public SavedLocationService(SavedLocationRepository savedLocationRepository, RiderProperties riderProperties) {
        this.savedLocationRepository = savedLocationRepository;
        this.riderProperties = riderProperties;
    }

    @Transactional
    public SavedLocationResponse create(UUID riderId, SavedLocationRequest request) {
        if (savedLocationRepository.countByRiderId(riderId) >= riderProperties.getMaxSavedLocations()) {
            throw new ConflictException(
                    "Maximum of " + riderProperties.getMaxSavedLocations() + " saved locations reached");
        }
        if (savedLocationRepository.existsByRiderIdAndLabelIgnoreCase(riderId, request.label())) {
            throw new ConflictException("A saved location with this label already exists");
        }
        SavedLocation location = new SavedLocation(UUID.randomUUID(), riderId, request.label(), request.address(),
                request.latitude(), request.longitude());
        try {
            savedLocationRepository.save(location);
        } catch (DataIntegrityViolationException e) {
            // Concurrent request won the unique-label race; translate rather than pre-check-and-lose the race.
            throw new ConflictException("A saved location with this label already exists");
        }
        return toResponse(location);
    }

    @Transactional(readOnly = true)
    public List<SavedLocationResponse> list(UUID riderId) {
        return savedLocationRepository.findByRiderIdOrderByCreatedAtAsc(riderId).stream()
                .map(SavedLocationService::toResponse)
                .toList();
    }

    @Transactional
    public void delete(UUID riderId, UUID locationId) {
        SavedLocation location = savedLocationRepository.findByIdAndRiderId(locationId, riderId)
                // 404, never 403 - confirming existence of another rider's resource is itself a leak.
                .orElseThrow(() -> new NotFoundException("Saved location not found"));
        savedLocationRepository.delete(location);
    }

    private static SavedLocationResponse toResponse(SavedLocation location) {
        return new SavedLocationResponse(location.getId(), location.getLabel(), location.getAddress(),
                location.getLatitude(), location.getLongitude(), location.getCreatedAt());
    }
}
