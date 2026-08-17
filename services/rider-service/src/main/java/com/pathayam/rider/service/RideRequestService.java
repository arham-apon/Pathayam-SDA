package com.pathayam.rider.service;

import com.pathayam.rider.domain.CancelReason;
import com.pathayam.rider.domain.RideRequest;
import com.pathayam.rider.domain.RideRequestStatus;
import com.pathayam.rider.domain.VehicleType;
import com.pathayam.rider.dto.*;
import com.pathayam.rider.messaging.OutboxWriter;
import com.pathayam.rider.messaging.RoutingKeys;
import com.pathayam.rider.messaging.payload.RideCancelledPayload;
import com.pathayam.rider.messaging.payload.RideRequestedPayload;
import com.pathayam.rider.repo.RideRequestRepository;
import com.pathayam.rider.util.EnumParsers;
import com.pathayam.rider.util.FareEstimator;
import com.pathayam.rider.util.GeoUtils;
import com.pathayam.rider.web.ConflictException;
import com.pathayam.rider.web.NotFoundException;
import com.pathayam.rider.web.ValidationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
public class RideRequestService {

    private static final double MIN_TRIP_DISTANCE_METERS = 50.0;
    private static final double MAX_TRIP_DISTANCE_KM = 100.0;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final RideRequestRepository rideRequestRepository;
    private final OutboxWriter outboxWriter;

    public RideRequestService(RideRequestRepository rideRequestRepository, OutboxWriter outboxWriter) {
        this.rideRequestRepository = rideRequestRepository;
        this.outboxWriter = outboxWriter;
    }

    @Transactional
    public RideRequestCreateResponse create(UUID riderId, RideRequestCreateRequest request) {
        VehicleType vehicleType = EnumParsers.parseVehicleType(request.vehicleType());

        double distanceKm = GeoUtils.distanceKm(request.pickupLatitude(), request.pickupLongitude(),
                request.dropoffLatitude(), request.dropoffLongitude());
        double distanceMeters = distanceKm * 1000.0;

        if (distanceMeters <= MIN_TRIP_DISTANCE_METERS) {
            throw new ValidationException("Pickup and dropoff are too close");
        }
        if (distanceKm > MAX_TRIP_DISTANCE_KM) {
            throw new ValidationException("Trip distance exceeds the maximum of " + (int) MAX_TRIP_DISTANCE_KM
                    + " km");
        }

        BigDecimal roundedDistance = GeoUtils.roundKm(distanceKm);
        int durationMinutes = FareEstimator.estimatedDurationMinutes(distanceKm);
        BigDecimal fare = FareEstimator.estimateFare(roundedDistance, durationMinutes, FareEstimator.DEFAULT_SURGE);

        RideRequest rideRequest = new RideRequest(UUID.randomUUID(), riderId,
                request.pickupLatitude(), request.pickupLongitude(), request.pickupAddress(),
                request.dropoffLatitude(), request.dropoffLongitude(), request.dropoffAddress(),
                vehicleType, roundedDistance, fare);

        try {
            rideRequestRepository.saveAndFlush(rideRequest);
        } catch (DataIntegrityViolationException e) {
            // uq_one_pending_per_rider caught the race - do not pre-check with a SELECT, which would itself race.
            // Match on the constraint, though: every integrity violation used to be reported
            // as a duplicate pending request, so a rider who had simply never created a
            // profile was told they already had a ride pending.
            String cause = String.valueOf(e.getMostSpecificCause().getMessage());
            if (cause.contains("ride_requests_rider_id_fkey")) {
                throw new NotFoundException("Rider profile not found. Create it with POST /riders/me first");
            }
            throw new ConflictException("You already have a pending ride request");
        }

        UUID correlationId = UUID.randomUUID();
        RideRequestedPayload payload = new RideRequestedPayload(
                rideRequest.getId(), riderId,
                rideRequest.getPickupLatitude(), rideRequest.getPickupLongitude(), rideRequest.getPickupAddress(),
                rideRequest.getDropoffLatitude(), rideRequest.getDropoffLongitude(), rideRequest.getDropoffAddress(),
                roundedDistance.doubleValue(), fare, rideRequest.getRequestedAt());
        outboxWriter.write(RoutingKeys.RIDE_REQUESTED, "ride.requested", rideRequest.getId(), payload,
                correlationId);

        return new RideRequestCreateResponse(rideRequest.getId(), rideRequest.getStatus().name(),
                roundedDistance.doubleValue(), fare, rideRequest.getRequestedAt());
    }

    @Transactional(readOnly = true)
    public RideRequestDetailResponse get(UUID riderId, UUID rideRequestId) {
        RideRequest rideRequest = rideRequestRepository.findByIdAndRiderId(rideRequestId, riderId)
                .orElseThrow(() -> new NotFoundException("Ride request not found"));
        return toDetail(rideRequest);
    }

    @Transactional(readOnly = true)
    public PageResponse<RideRequestDetailResponse> list(UUID riderId, int page, int size, String status) {
        int safePage = Math.max(page, 0);
        int safeSize = clampPageSize(size);
        PageRequest pageRequest = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "requestedAt"));

        Page<RideRequest> result;
        if (status != null && !status.isBlank()) {
            RideRequestStatus parsed;
            try {
                parsed = RideRequestStatus.valueOf(status.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new ValidationException("status must be one of: PENDING, MATCHED, NO_DRIVER_FOUND, CANCELLED");
            }
            result = rideRequestRepository.findByRiderIdAndStatusOrderByRequestedAtDesc(riderId, parsed, pageRequest);
        } else {
            result = rideRequestRepository.findByRiderIdOrderByRequestedAtDesc(riderId, pageRequest);
        }
        return PageResponse.of(result.map(RideRequestService::toDetail));
    }

    @Transactional
    public void cancel(UUID riderId, UUID rideRequestId, CancelRideRequest request) {
        CancelReason reason = EnumParsers.parseCancelReason(request.reason());
        RideRequest rideRequest = rideRequestRepository.findByIdAndRiderId(rideRequestId, riderId)
                .orElseThrow(() -> new NotFoundException("Ride request not found"));

        if (rideRequest.getStatus() == RideRequestStatus.MATCHED) {
            throw new ConflictException("Ride already matched; cancel the trip instead");
        }
        if (rideRequest.getStatus() != RideRequestStatus.PENDING) {
            throw new ConflictException("Ride request is not in a cancellable state");
        }

        rideRequest.markCancelled(reason);
        rideRequestRepository.save(rideRequest);

        RideCancelledPayload payload = new RideCancelledPayload(rideRequest.getId(), riderId, reason.name(),
                rideRequest.getResolvedAt());
        outboxWriter.write(RoutingKeys.RIDE_CANCELLED, "ride.cancelled", rideRequest.getId(), payload,
                UUID.randomUUID());
    }

    private static int clampPageSize(int size) {
        if (size <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }

    private static RideRequestDetailResponse toDetail(RideRequest r) {
        return new RideRequestDetailResponse(r.getId(), r.getStatus().name(), r.getMatchedTripId(),
                r.getMatchedDriverId(), r.getPickupAddress(), r.getDropoffAddress(), r.getEstimatedFare(),
                r.getRequestedAt(), r.getResolvedAt());
    }
}
