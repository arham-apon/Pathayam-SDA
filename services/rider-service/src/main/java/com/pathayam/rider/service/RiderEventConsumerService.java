package com.pathayam.rider.service;

import com.pathayam.rider.domain.*;
import com.pathayam.rider.messaging.OutboxWriter;
import com.pathayam.rider.messaging.RoutingKeys;
import com.pathayam.rider.messaging.payload.*;
import com.pathayam.rider.repo.ProcessedEventRepository;
import com.pathayam.rider.repo.RideRequestRepository;
import com.pathayam.rider.repo.RiderRepository;
import com.pathayam.rider.repo.RiderTripHistoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Business logic for the five consumers Rider Service owns (arham_apon_utsho.md §2.5).
 * Every public method here begins by inserting the eventId into processed_event
 * in the same transaction as the state change; a duplicate-key violation rolls
 * the whole transaction back (nothing to undo, since it is the first
 * statement) and the caller treats that as "already handled, ack and move on".
 */
@Service
public class RiderEventConsumerService {

    private static final Logger log = LoggerFactory.getLogger(RiderEventConsumerService.class);

    private final ProcessedEventRepository processedEventRepository;
    private final RideRequestRepository rideRequestRepository;
    private final RiderTripHistoryRepository riderTripHistoryRepository;
    private final RiderRepository riderRepository;
    private final OutboxWriter outboxWriter;

    public RiderEventConsumerService(ProcessedEventRepository processedEventRepository,
                                      RideRequestRepository rideRequestRepository,
                                      RiderTripHistoryRepository riderTripHistoryRepository,
                                      RiderRepository riderRepository,
                                      OutboxWriter outboxWriter) {
        this.processedEventRepository = processedEventRepository;
        this.rideRequestRepository = rideRequestRepository;
        this.riderTripHistoryRepository = riderTripHistoryRepository;
        this.riderRepository = riderRepository;
        this.outboxWriter = outboxWriter;
    }

    @Transactional
    public void applyRideMatched(UUID eventId, RideMatchedPayload payload) {
        markProcessedOrThrow(eventId);

        RideRequest rideRequest = rideRequestRepository.findByIdForUpdate(payload.rideRequestId()).orElse(null);
        if (rideRequest == null) {
            log.warn("ride.matched for unknown rideRequestId={}", payload.rideRequestId());
            return;
        }

        if (rideRequest.getStatus() == RideRequestStatus.PENDING) {
            rideRequest.markMatched(payload.tripId(), payload.driverId());
            rideRequestRepository.save(rideRequest);

            RiderTripHistory history = riderTripHistoryRepository.findByIdForUpdate(payload.tripId()).orElse(null);
            if (history == null) {
                history = new RiderTripHistory(payload.tripId(), payload.rideRequestId(), payload.riderId(),
                        payload.driverId(), TripHistoryStatus.MATCHED, rideRequest.getPickupAddress(),
                        rideRequest.getDropoffAddress());
                riderTripHistoryRepository.save(history);
            }
        } else if (rideRequest.getStatus() == RideRequestStatus.CANCELLED) {
            // The rider cancelled in the same instant the match landed. Do not overwrite CANCELLED;
            // tell Matching/Trip to unwind via a compensating event (edge case B12).
            log.warn("ride.matched arrived for rideRequestId={} which is already CANCELLED; emitting compensating "
                    + "ride.cancelled", payload.rideRequestId());
            CancelReason reason = rideRequest.getCancelReason() != null
                    ? rideRequest.getCancelReason() : CancelReason.OTHER;
            RideCancelledPayload compensating = new RideCancelledPayload(rideRequest.getId(),
                    rideRequest.getRiderId(), reason.name(), Instant.now());
            outboxWriter.write(RoutingKeys.RIDE_CANCELLED, "ride.cancelled", rideRequest.getId(), compensating,
                    UUID.randomUUID());
        } else {
            log.warn("ride.matched arrived for rideRequestId={} in unexpected status={}", payload.rideRequestId(),
                    rideRequest.getStatus());
        }
    }

    @Transactional
    public void applyNoDriverFound(UUID eventId, NoDriverFoundPayload payload) {
        markProcessedOrThrow(eventId);

        RideRequest rideRequest = rideRequestRepository.findByIdForUpdate(payload.rideRequestId()).orElse(null);
        if (rideRequest != null && rideRequest.getStatus() == RideRequestStatus.PENDING) {
            rideRequest.markNoDriverFound();
            rideRequestRepository.save(rideRequest);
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

        RiderTripHistory history = riderTripHistoryRepository.findByIdForUpdate(payload.tripId()).orElse(null);
        if (history == null) {
            history = new RiderTripHistory(payload.tripId(), payload.rideRequestId(), payload.riderId(),
                    payload.driverId(), newStatus, null, null);
            applyFields(history, payload, newStatus);
            riderTripHistoryRepository.save(history);
            if (newStatus.countsAsCompletedTrip()) {
                incrementRiderTotalTrips(payload.riderId());
            }
            return;
        }

        if (newStatus.rank() < history.getStatus().rank()) {
            log.info("Ignoring out-of-order trip.status.changed for tripId={}: stored={} incoming={}",
                    payload.tripId(), history.getStatus(), newStatus);
            return;
        }

        boolean wasCounting = history.getStatus().countsAsCompletedTrip();
        applyFields(history, payload, newStatus);
        riderTripHistoryRepository.save(history);

        if (!wasCounting && newStatus.countsAsCompletedTrip()) {
            incrementRiderTotalTrips(payload.riderId());
        }
    }

    @Transactional
    public void applyTripRated(UUID eventId, TripRatedPayload payload) {
        if (payload.score() < 1 || payload.score() > 5) {
            // Non-retryable: a malformed score is malformed forever (edge case B16).
            throw new IllegalArgumentException("trip.rated score out of range: " + payload.score());
        }
        markProcessedOrThrow(eventId);

        if ("DRIVER_TO_RIDER".equals(payload.direction())) {
            riderRepository.findById(payload.rateeId()).ifPresent(rider -> {
                rider.addRating(payload.score());
                riderRepository.save(rider);
            });
        } else if ("RIDER_TO_DRIVER".equals(payload.direction())) {
            riderTripHistoryRepository.findByIdForUpdate(payload.tripId()).ifPresent(history -> {
                history.applyDriverRatingGiven((short) payload.score());
                riderTripHistoryRepository.save(history);
            });
        } else {
            log.warn("trip.rated with unknown direction={}", payload.direction());
        }
    }

    @Transactional
    public void applyPaymentSettled(UUID eventId, PaymentSettledPayload payload) {
        markProcessedOrThrow(eventId);

        RiderTripHistory history = riderTripHistoryRepository.findByIdForUpdate(payload.tripId()).orElse(null);
        if (history == null) {
            // Out-of-order delivery (edge case B15): payment.settled arrived before this service's own
            // trip.status.changed consumer created the row. PaymentSettledPayload carries no rideRequestId,
            // so a placeholder equal to tripId is used; trip.status.changed does not touch ride_request_id,
            // so this placeholder is a documented, harmless limitation rather than silent data corruption.
            history = new RiderTripHistory(payload.tripId(), payload.tripId(), payload.riderId(), payload.driverId(),
                    TripHistoryStatus.MATCHED, null, null);
        }
        history.applyPaymentSettled(payload.status(), payload.amount());
        riderTripHistoryRepository.save(history);
    }

    private void applyFields(RiderTripHistory history, TripStatusChangedPayload payload, TripHistoryStatus newStatus) {
        BigDecimal distanceKm = BigDecimal.valueOf(payload.distanceKm());
        Integer durationSeconds = payload.durationSeconds();
        Instant startedAt = newStatus == TripHistoryStatus.ONGOING ? payload.changedAt() : null;
        Instant endedAt = newStatus.isTerminal() ? payload.changedAt() : null;
        history.applyStatusChange(newStatus, distanceKm, durationSeconds, payload.fare(), payload.cancellationFee(),
                startedAt, endedAt);
    }

    private void incrementRiderTotalTrips(UUID riderId) {
        riderRepository.findById(riderId).ifPresent(rider -> {
            rider.incrementTotalTrips();
            riderRepository.save(rider);
        });
    }

    private void markProcessedOrThrow(UUID eventId) {
        processedEventRepository.saveAndFlush(new ProcessedEvent(eventId));
    }
}
