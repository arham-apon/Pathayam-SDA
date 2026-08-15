package com.pathayam.rider.repo;

import com.pathayam.rider.domain.RideRequest;
import com.pathayam.rider.domain.RideRequestStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;

public interface RideRequestRepository extends JpaRepository<RideRequest, UUID> {

    Optional<RideRequest> findByIdAndRiderId(UUID id, UUID riderId);

    Page<RideRequest> findByRiderIdOrderByRequestedAtDesc(UUID riderId, Pageable pageable);

    Page<RideRequest> findByRiderIdAndStatusOrderByRequestedAtDesc(UUID riderId, RideRequestStatus status,
                                                                    Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RideRequest r where r.id = :id")
    Optional<RideRequest> findByIdForUpdate(UUID id);
}
