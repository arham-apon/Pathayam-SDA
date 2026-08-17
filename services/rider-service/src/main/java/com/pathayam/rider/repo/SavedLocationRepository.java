package com.pathayam.rider.repo;

import com.pathayam.rider.domain.SavedLocation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SavedLocationRepository extends JpaRepository<SavedLocation, UUID> {

    List<SavedLocation> findByRiderIdOrderByCreatedAtAsc(UUID riderId);

    long countByRiderId(UUID riderId);

    Optional<SavedLocation> findByIdAndRiderId(UUID id, UUID riderId);

    boolean existsByRiderIdAndLabelIgnoreCase(UUID riderId, String label);
}
