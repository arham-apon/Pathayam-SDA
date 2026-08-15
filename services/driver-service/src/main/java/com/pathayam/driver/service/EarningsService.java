package com.pathayam.driver.service;

import com.pathayam.driver.domain.TripHistoryStatus;
import com.pathayam.driver.dto.EarningsResponse;
import com.pathayam.driver.repo.DriverTripHistoryRepository;
import com.pathayam.driver.web.ValidationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/** GET /drivers/me/earnings (arham_apon_utsho.md §3.4). {@code to} is exclusive, max range 366 days. */
@Service
public class EarningsService {

    private static final long MAX_RANGE_DAYS = 366;
    private static final Set<TripHistoryStatus> COMPLETED_STATUSES =
            EnumSet.of(TripHistoryStatus.COMPLETED, TripHistoryStatus.PAID);

    private final DriverTripHistoryRepository driverTripHistoryRepository;

    public EarningsService(DriverTripHistoryRepository driverTripHistoryRepository) {
        this.driverTripHistoryRepository = driverTripHistoryRepository;
    }

    @Transactional(readOnly = true)
    public EarningsResponse getEarnings(UUID driverId, LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new ValidationException("from and to are required");
        }
        if (from.isAfter(to)) {
            // edge case B54
            throw new ValidationException("from must not be after to");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_RANGE_DAYS) {
            // edge case B55
            throw new ValidationException("Date range must not exceed " + MAX_RANGE_DAYS + " days");
        }

        Instant fromInstant = from.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant toInstant = to.atStartOfDay(ZoneOffset.UTC).toInstant();

        long tripCount = driverTripHistoryRepository.countCompletedTrips(
                driverId, COMPLETED_STATUSES, fromInstant, toInstant);
        BigDecimal grossFare = driverTripHistoryRepository.sumGrossFare(
                        driverId, COMPLETED_STATUSES, fromInstant, toInstant)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal earnings = driverTripHistoryRepository.sumEarnings(
                        driverId, COMPLETED_STATUSES, fromInstant, toInstant)
                .setScale(2, RoundingMode.HALF_UP);

        // edge case B56: a driver with no trips gets zeroed BigDecimals, never null
        return new EarningsResponse(from, to, tripCount, grossFare, earnings, "BDT");
    }
}
