package com.pathayam.driver.service;

import com.pathayam.driver.config.DriverProperties;
import com.pathayam.driver.domain.*;
import com.pathayam.driver.messaging.OutboxWriter;
import com.pathayam.driver.messaging.RoutingKeys;
import com.pathayam.driver.messaging.payload.*;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.repo.DriverTripHistoryRepository;
import com.pathayam.driver.repo.ProcessedEventRepository;
import com.pathayam.driver.util.EarningsCalculator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Business logic for the four consumers Driver Service owns (arham_apon_utsho.md §3.8). */
@Service
public class DriverEventConsumerService {

    private static final Logger log = LoggerFactory.getLogger(DriverEventConsumerService.class);

    private final ProcessedEventRepository processedEventRepository;
    private final DriverRepository driverRepository;
    private final DriverTripHistoryRepository driverTripHistoryRepository;
    private final OutboxWriter outboxWriter;
    private final DriverEventPayloadFactory payloadFactory;
    private final DriverProperties driverProperties;

    public DriverEventConsumerService(ProcessedEventRepository processedEventRepository,
                                       DriverRepository driverRepository,
                                       DriverTripHistoryRepository driverTripHistoryRepository,
                                       OutboxWriter outboxWriter, DriverEventPayloadFactory payloadFactory,
                                       DriverProperties driverProperties) {
        this.processedEventRepository = processedEventRepository;
        this.driverRepository = driverRepository;
        this.driverTripHistoryRepository = driverTripHistoryRepository;
        this.outboxWriter = outboxWriter;
        this.payloadFactory = payloadFactory;
        this.driverProperties = driverProperties;
    }

    @Transactional
    public void applyRideMatched(UUID eventId, RideMatchedPayload payload) {
        markProcessedOrThrow(eventId);

        Driver driver = driverRepository.findByIdForUpdate(payload.driverId()).orElse(null);
        if (driver == null) {
            log.warn("ride.matched for unknown driverId={}", payload.driverId());
            return;
        }

        if (driver.getAvailability() == Availability.AVAILABLE) {
            driver.assignTrip(payload.tripId());
            driverRepository.save(driver);

            if (driverTripHistoryRepository.findByIdForUpdate(payload.tripId()).isEmpty()) {
                DriverTripHistory history = new DriverTripHistory(payload.tripId(), payload.driverId(),
                        payload.riderId(), TripHistoryStatus.MATCHED);
                driverTripHistoryRepository.save(history);
            }
        } else if (driver.getAvailability() == Availability.BUSY
                && !payload.tripId().equals(driver.getActiveTripId())) {
            // edge case B44: package C's double-assignment guard failed - do not compound it by overwriting.
            log.error("ride.matched for driverId={} who is already BUSY on a different trip (active={}, "
                    + "incoming={}); state left unchanged", payload.driverId(), driver.getActiveTripId(),
                    payload.tripId());
        } else {
            log.warn("ride.matched for driverId={} in unexpected availability={}", payload.driverId(),
                    driver.getAvailability());
        }
    }

    @Transactional
    public void applyTripStatusChanged(UUID eventId, TripStatusChangedPayload payload) {
        markProcessedOrThrow(eventId);

        TripHistoryStatus newStatus;
        try {
            newStatus = TripHistoryStatus.fromWire(payload.status());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown trip status in trip.status.changed: " + payload.status());
        }

        DriverTripHistory history = driverTripHistoryRepository.findByIdForUpdate(payload.tripId()).orElse(null);
        if (history == null) {
            history = new DriverTripHistory(payload.tripId(), payload.driverId(), payload.riderId(), newStatus);
            applyFields(history, payload, newStatus);
            driverTripHistoryRepository.save(history);
            if (newStatus.countsAsCompletedTrip()) {
                incrementDriverTotalTrips(payload.driverId());
            }
        } else {
            if (newStatus.rank() < history.getStatus().rank()) {
                log.info("Ignoring out-of-order trip.status.changed for tripId={}: stored={} incoming={}",
                        payload.tripId(), history.getStatus(), newStatus);
                return;
            }
            boolean wasCounting = history.getStatus().countsAsCompletedTrip();
            applyFields(history, payload, newStatus);
            driverTripHistoryRepository.save(history);
            if (!wasCounting && newStatus.countsAsCompletedTrip()) {
                incrementDriverTotalTrips(payload.driverId());
            }
        }

        if (newStatus.isTerminal()) {
            freeDriverIfOnThisTrip(payload.driverId(), payload.tripId());
        }
    }

    @Transactional
    public void applyTripRated(UUID eventId, TripRatedPayload payload) {
        if (payload.score() < 1 || payload.score() > 5) {
            throw new IllegalArgumentException("trip.rated score out of range: " + payload.score());
        }
        markProcessedOrThrow(eventId);

        if ("RIDER_TO_DRIVER".equals(payload.direction())) {
            driverRepository.findById(payload.rateeId()).ifPresent(driver -> {
                driver.addRating(payload.score());
                driverRepository.save(driver);
            });
        } else if ("DRIVER_TO_RIDER".equals(payload.direction())) {
            driverTripHistoryRepository.findByIdForUpdate(payload.tripId()).ifPresent(history -> {
                history.applyRiderRatingGiven((short) payload.score());
                driverTripHistoryRepository.save(history);
            });
        } else {
            log.warn("trip.rated with unknown direction={}", payload.direction());
        }
    }

    @Transactional
    public void applyPaymentSettled(UUID eventId, PaymentSettledPayload payload) {
        markProcessedOrThrow(eventId);

        DriverTripHistory history = driverTripHistoryRepository.findByIdForUpdate(payload.tripId()).orElse(null);
        if (history == null) {
            history = new DriverTripHistory(payload.tripId(), payload.driverId(), payload.riderId(),
                    TripHistoryStatus.MATCHED);
        }

        switch (payload.status()) {
            case "SUCCEEDED" -> {
                BigDecimal earnings = EarningsCalculator.driverEarnings(payload.amount(),
                        driverProperties.getEarningsShare());
                history.applyPaymentSucceeded(payload.amount(), earnings);
                driverTripHistoryRepository.save(history);
                driverRepository.findById(payload.driverId()).ifPresent(driver -> {
                    driver.creditEarnings(earnings);
                    driverRepository.save(driver);
                });
            }
            case "FAILED" -> {
                history.applyPaymentFailed();
                driverTripHistoryRepository.save(history);
                // lifetime_earnings is left untouched - nothing was ever credited for this settlement.
            }
            case "REFUNDED" -> {
                // Never recompute from amount, which may differ from what was actually credited; reverse
                // exactly what this trip's driver_earnings column already holds, then zero it (edge case B50).
                BigDecimal previouslyCredited = history.getDriverEarnings() != null
                        ? history.getDriverEarnings() : BigDecimal.ZERO;
                history.applyPaymentRefunded();
                driverTripHistoryRepository.save(history);
                driverRepository.findById(payload.driverId()).ifPresent(driver -> {
                    driver.debitEarnings(previouslyCredited);
                    driverRepository.save(driver);
                });
            }
            default -> log.warn("payment.settled with unknown status={}", payload.status());
        }
    }

    private void applyFields(DriverTripHistory history, TripStatusChangedPayload payload,
                              TripHistoryStatus newStatus) {
        BigDecimal distanceKm = BigDecimal.valueOf(payload.distanceKm());
        Integer durationSeconds = payload.durationSeconds();
        Instant startedAt = newStatus == TripHistoryStatus.ONGOING ? payload.changedAt() : null;
        Instant endedAt = newStatus.isTerminal() ? payload.changedAt() : null;
        history.applyStatusChange(newStatus, distanceKm, durationSeconds, payload.fare(), payload.cancellationFee(),
                startedAt, endedAt);
    }

    private void freeDriverIfOnThisTrip(UUID driverId, UUID tripId) {
        Driver driver = driverRepository.findByIdForUpdate(driverId).orElse(null);
        if (driver == null) {
            return;
        }
        if (driver.getAvailability() == Availability.BUSY && tripId.equals(driver.getActiveTripId())) {
            driver.freeFromTrip();
            driverRepository.save(driver);
            DriverAvailabilityChangedPayload payload = payloadFactory.buildAvailabilityChanged(driver);
            outboxWriter.write(RoutingKeys.DRIVER_AVAILABILITY_CHANGED, "driver.availability.changed", driverId,
                    payload, UUID.randomUUID());
        }
        // else: already freed (edge case B47) - stays AVAILABLE, no second event published.
    }

    private void incrementDriverTotalTrips(UUID driverId) {
        driverRepository.findById(driverId).ifPresent(driver -> {
            driver.incrementTotalTrips();
            driverRepository.save(driver);
        });
    }

    private void markProcessedOrThrow(UUID eventId) {
        processedEventRepository.saveAndFlush(new ProcessedEvent(eventId));
    }
}
