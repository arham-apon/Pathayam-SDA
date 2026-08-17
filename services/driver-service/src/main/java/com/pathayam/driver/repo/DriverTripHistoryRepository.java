package com.pathayam.driver.repo;

import com.pathayam.driver.domain.DriverTripHistory;
import com.pathayam.driver.domain.TripHistoryStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface DriverTripHistoryRepository extends JpaRepository<DriverTripHistory, UUID> {

    Page<DriverTripHistory> findByDriverIdOrderByUpdatedAtDescTripIdDesc(UUID driverId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select h from DriverTripHistory h where h.tripId = :tripId")
    Optional<DriverTripHistory> findByIdForUpdate(UUID tripId);

    // Bound enum parameters, not string literals in the JPQL, so this works regardless of how the provider
    // maps a STRING-enumerated column in a literal IN-clause comparison.
    @Query("select count(h) from DriverTripHistory h where h.driverId = :driverId "
            + "and h.status in :statuses and h.updatedAt >= :from and h.updatedAt < :to")
    long countCompletedTrips(@Param("driverId") UUID driverId, @Param("statuses") Collection<TripHistoryStatus> statuses,
                              @Param("from") Instant from, @Param("to") Instant to);

    @Query("select coalesce(sum(h.fare), 0) from DriverTripHistory h where h.driverId = :driverId "
            + "and h.status in :statuses and h.updatedAt >= :from and h.updatedAt < :to")
    BigDecimal sumGrossFare(@Param("driverId") UUID driverId, @Param("statuses") Collection<TripHistoryStatus> statuses,
                             @Param("from") Instant from, @Param("to") Instant to);

    @Query("select coalesce(sum(h.driverEarnings), 0) from DriverTripHistory h where h.driverId = :driverId "
            + "and h.status in :statuses and h.updatedAt >= :from and h.updatedAt < :to")
    BigDecimal sumEarnings(@Param("driverId") UUID driverId, @Param("statuses") Collection<TripHistoryStatus> statuses,
                            @Param("from") Instant from, @Param("to") Instant to);
}
