package com.pathayam.rider.service;

import com.pathayam.rider.domain.CancelReason;
import com.pathayam.rider.domain.RideRequest;
import com.pathayam.rider.domain.RideRequestStatus;
import com.pathayam.rider.domain.VehicleType;
import com.pathayam.rider.dto.CancelRideRequest;
import com.pathayam.rider.dto.RideRequestCreateRequest;
import com.pathayam.rider.messaging.OutboxWriter;
import com.pathayam.rider.repo.RideRequestRepository;
import com.pathayam.rider.web.ConflictException;
import com.pathayam.rider.web.NotFoundException;
import com.pathayam.rider.web.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RideRequestServiceTest {

    @Mock
    private RideRequestRepository rideRequestRepository;
    @Mock
    private OutboxWriter outboxWriter;

    private RideRequestService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new RideRequestService(rideRequestRepository, outboxWriter);
        when(rideRequestRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(rideRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private RideRequestCreateRequest requestWith(double pLat, double pLon, double dLat, double dLon) {
        return new RideRequestCreateRequest(pLat, pLon, "Gulshan 1", dLat, dLon, "Dhanmondi 27", "CAR");
    }

    @Test
    void pickupEqualsDropoffIsRejectedAsTooClose() {
        // edge case B2
        RideRequestCreateRequest req = requestWith(23.780636, 90.419325, 23.780636, 90.419325);
        assertThatThrownBy(() -> service.create(UUID.randomUUID(), req))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("too close");
    }

    @Test
    void fortyMetersApartIsRejectedBelowFiftyMeterThreshold() {
        // edge case B3: ~40m apart (threshold is 50m)
        RideRequestCreateRequest req = requestWith(23.780636, 90.419325, 23.780996, 90.419325);
        assertThatThrownBy(() -> service.create(UUID.randomUUID(), req))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("too close");
    }

    @Test
    void oneHundredFiftyKilometersIsRejectedAboveMaxDistance() {
        // edge case B4
        RideRequestCreateRequest req = requestWith(23.780636, 90.419325, 25.18, 90.419325);
        assertThatThrownBy(() -> service.create(UUID.randomUUID(), req))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void unknownVehicleTypeIsRejected() {
        // edge case B7
        RideRequestCreateRequest req = new RideRequestCreateRequest(23.780636, 90.419325, "Gulshan 1",
                23.750890, 90.393500, "Dhanmondi 27", "HELICOPTER");
        assertThatThrownBy(() -> service.create(UUID.randomUUID(), req))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("BIKE");
    }

    @Test
    void duplicatePendingRequestIsTranslatedToConflict() {
        // edge case B1: the unique index violation, not a pre-check, decides this
        RideRequestCreateRequest req = requestWith(23.780636, 90.419325, 23.750890, 90.393500);
        when(rideRequestRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));

        assertThatThrownBy(() -> service.create(UUID.randomUUID(), req))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void aRiderWithNoProfileIsNotToldTheyHaveARequestPending() {
        // The foreign key to riders(id) is the violation when a caller has registered
        // with the identity service but never created a rider profile. Reporting that as
        // a duplicate pending request sends them looking for a request that never existed.
        RideRequestCreateRequest req = requestWith(23.780636, 90.419325, 23.750890, 90.393500);
        when(rideRequestRepository.saveAndFlush(any())).thenThrow(
                new DataIntegrityViolationException("insert or update on table \"ride_requests\" violates"
                        + " foreign key constraint \"ride_requests_rider_id_fkey\""));

        assertThatThrownBy(() -> service.create(UUID.randomUUID(), req))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("POST /riders/me");
    }

    @Test
    void cancelMatchedRequestIsConflictNotCancellation() {
        // edge case B9
        UUID riderId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        RideRequest matched = new RideRequest(requestId, riderId, 23.78, 90.42, "A", 23.75, 90.39, "B",
                VehicleType.CAR, new BigDecimal("6.482"), new BigDecimal("224.60"));
        matched.markMatched(UUID.randomUUID(), UUID.randomUUID());
        when(rideRequestRepository.findByIdAndRiderId(requestId, riderId)).thenReturn(Optional.of(matched));

        assertThatThrownBy(() -> service.cancel(riderId, requestId, new CancelRideRequest("RIDER_CHANGED_MIND")))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("cancel the trip instead");
    }

    @Test
    void cancelAlreadyCancelledRequestIsConflictAndPublishesNoSecondEvent() {
        // edge case B10
        UUID riderId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        RideRequest cancelled = new RideRequest(requestId, riderId, 23.78, 90.42, "A", 23.75, 90.39, "B",
                VehicleType.CAR, new BigDecimal("6.482"), new BigDecimal("224.60"));
        cancelled.markCancelled(CancelReason.OTHER);
        when(rideRequestRepository.findByIdAndRiderId(requestId, riderId)).thenReturn(Optional.of(cancelled));

        assertThatThrownBy(() -> service.cancel(riderId, requestId, new CancelRideRequest("OTHER")))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(outboxWriter);
    }

    @Test
    void cancelAnotherRidersRequestIsNotFoundNeverForbidden() {
        // edge case B11: 404, not 403 - must not confirm existence of someone else's resource
        UUID riderId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        when(rideRequestRepository.findByIdAndRiderId(requestId, riderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.cancel(riderId, requestId, new CancelRideRequest("OTHER")))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void cancelPendingRequestSucceedsAndPublishesOnce() {
        // edge case B8
        UUID riderId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        RideRequest pending = new RideRequest(requestId, riderId, 23.78, 90.42, "A", 23.75, 90.39, "B",
                VehicleType.CAR, new BigDecimal("6.482"), new BigDecimal("224.60"));
        when(rideRequestRepository.findByIdAndRiderId(requestId, riderId)).thenReturn(Optional.of(pending));

        service.cancel(riderId, requestId, new CancelRideRequest("RIDER_CHANGED_MIND"));

        assertThat(pending.getStatus()).isEqualTo(RideRequestStatus.CANCELLED);
        verify(outboxWriter, times(1)).write(eq("pathayam.ride.cancelled"), eq("ride.cancelled"), eq(requestId),
                any(), any());
    }

    @Test
    void listClampsOversizedPageToMaximum() {
        // edge case B20: size=10000 clamped to 100
        UUID riderId = UUID.randomUUID();
        org.springframework.data.domain.Page<RideRequest> emptyPage =
                org.springframework.data.domain.Page.empty();
        when(rideRequestRepository.findByRiderIdOrderByRequestedAtDesc(eq(riderId), any())).thenReturn(emptyPage);

        service.list(riderId, 0, 10000, null);

        org.mockito.ArgumentCaptor<org.springframework.data.domain.Pageable> captor =
                org.mockito.ArgumentCaptor.forClass(org.springframework.data.domain.Pageable.class);
        verify(rideRequestRepository).findByRiderIdOrderByRequestedAtDesc(eq(riderId), captor.capture());
        assertThat(captor.getValue().getPageSize()).isEqualTo(100);
    }
}
