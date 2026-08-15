package com.pathayam.rider.repo;

import com.pathayam.rider.domain.RiderTripHistory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;

public interface RiderTripHistoryRepository extends JpaRepository<RiderTripHistory, UUID> {

    Page<RiderTripHistory> findByRiderIdOrderByUpdatedAtDescTripIdDesc(UUID riderId, Pageable pageable);

    Page<RiderTripHistory> findByRiderIdAndStatusOrderByUpdatedAtDescTripIdDesc(UUID riderId, String status,
                                                                                 Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from RiderTripHistory h where h.tripId = :tripId")
    Optional<RiderTripHistory> findByIdForUpdate(UUID tripId);
}
