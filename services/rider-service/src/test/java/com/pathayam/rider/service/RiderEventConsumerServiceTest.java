package com.pathayam.rider.service;

import com.pathayam.rider.domain.*;
import com.pathayam.rider.messaging.OutboxWriter;
import com.pathayam.rider.messaging.payload.PaymentSettledPayload;
import com.pathayam.rider.messaging.payload.RideMatchedPayload;
import com.pathayam.rider.messaging.payload.TripRatedPayload;
import com.pathayam.rider.messaging.payload.TripStatusChangedPayload;
import com.pathayam.rider.repo.ProcessedEventRepository;
import com.pathayam.rider.repo.RideRequestRepository;
import com.pathayam.rider.repo.RiderRepository;
import com.pathayam.rider.repo.RiderTripHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RiderEventConsumerServiceTest {

    @Mock
    private ProcessedEventRepository processedEventRepository;
    @Mock
    private RideRequestRepository rideRequestRepository;
    @Mock
    private RiderTripHistoryRepository riderTripHistoryRepository;
    @Mock
    private RiderRepository riderRepository;
    @Mock
    private OutboxWriter outboxWriter;

    private RiderEventConsumerService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new RiderEventConsumerService(processedEventRepository, rideRequestRepository,
                riderTripHistoryRepository, riderRepository, outboxWriter);
        when(processedEventRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(rideRequestRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(riderTripHistoryRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(riderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void rideMatchedForACancelledRequestStaysCancelledAndEmitsCompensatingEvent() {
        // edge case B12
        UUID rideRequestId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        RideRequest cancelled = new RideRequest(rideRequestId, riderId, 23.78, 90.42, "A", 23.75, 90.39, "B",
                VehicleType.CAR, new BigDecimal("6.482"), new BigDecimal("224.60"));
        cancelled.markCancelled(CancelReason.RIDER_CHANGED_MIND);
        when(rideRequestRepository.findByIdForUpdate(rideRequestId)).thenReturn(Optional.of(cancelled));

        RideMatchedPayload payload = new RideMatchedPayload(rideRequestId, riderId, UUID.randomUUID(),
                UUID.randomUUID(), "CAR", Instant.now(), 23.78, 90.42, 23.75, 90.39, 6.482,
                new BigDecimal("224.60"));

        service.applyRideMatched(UUID.randomUUID(), payload);

        assertThat(cancelled.getStatus()).isEqualTo(RideRequestStatus.CANCELLED);
        verify(outboxWriter).write(eq("pathayam.ride.cancelled"), eq("ride.cancelled"), eq(rideRequestId), any(),
                any());
        verifyNoInteractions(riderTripHistoryRepository);
    }

    @Test
    void tripStatusRegressionAfterCompletedIsIgnored() {
        // edge case B14
        UUID tripId = UUID.randomUUID();
        RiderTripHistory history = new RiderTripHistory(tripId, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), TripHistoryStatus.COMPLETED, "A", "B");
        when(riderTripHistoryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.of(history));

        TripStatusChangedPayload replayedOngoing = new TripStatusChangedPayload(tripId, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), "ONGOING", "ONGOING", 0.0, 0, null, null, Instant.now());

        service.applyTripStatusChanged(UUID.randomUUID(), replayedOngoing);

        assertThat(history.getStatus()).isEqualTo(TripHistoryStatus.COMPLETED);
        verify(riderTripHistoryRepository, never()).save(any());
    }

    @Test
    void paymentSettledBeforeTripStatusChangedCreatesRowAndLaterStatusDoesNotNullFare() {
        // edge case B15
        UUID tripId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        when(riderTripHistoryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.empty());

        PaymentSettledPayload paymentPayload = new PaymentSettledPayload(UUID.randomUUID(), tripId, riderId,
                driverId, new BigDecimal("244.60"), "BDT", "SUCCEEDED", "MOCK_CARD", Instant.now());
        service.applyPaymentSettled(UUID.randomUUID(), paymentPayload);

        org.mockito.ArgumentCaptor<RiderTripHistory> captor = org.mockito.ArgumentCaptor.forClass(RiderTripHistory.class);
        verify(riderTripHistoryRepository).save(captor.capture());
        assertThat(captor.getValue().getFare()).isEqualByComparingTo("244.60");
        assertThat(captor.getValue().getPaymentStatus()).isEqualTo("SUCCEEDED");

        // now trip.status.changed COMPLETED arrives with a null fare in this hypothetical (already settled) - must not null it out
        when(riderTripHistoryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.of(captor.getValue()));
        TripStatusChangedPayload statusPayload = new TripStatusChangedPayload(tripId, UUID.randomUUID(), riderId,
                driverId, "ONGOING", "COMPLETED", 6.912, 1140, null, null, Instant.now());
        service.applyTripStatusChanged(UUID.randomUUID(), statusPayload);

        assertThat(captor.getValue().getFare()).isEqualByComparingTo("244.60");
    }

    @Test
    void tripRatedScoreOfZeroIsRejected() {
        // edge case B16
        TripRatedPayload payload = new TripRatedPayload(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "RIDER_TO_DRIVER", 0, "bad", Instant.now());
        assertThatThrownBy(() -> service.applyTripRated(UUID.randomUUID(), payload))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(processedEventRepository, riderRepository, riderTripHistoryRepository);
    }

    @Test
    void tripRatedScoreOfSixIsRejected() {
        // edge case B16
        TripRatedPayload payload = new TripRatedPayload(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "RIDER_TO_DRIVER", 6, "bad", Instant.now());
        assertThatThrownBy(() -> service.applyTripRated(UUID.randomUUID(), payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void totalTripsIncrementedExactlyOnceAcrossCompletedThenPaid() {
        UUID tripId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Rider rider = new Rider(riderId, "Rahim", "+880171", "r@x.com", null);
        when(riderRepository.findById(riderId)).thenReturn(Optional.of(rider));

        RiderTripHistory history = new RiderTripHistory(tripId, UUID.randomUUID(), riderId, UUID.randomUUID(),
                TripHistoryStatus.ONGOING, "A", "B");
        when(riderTripHistoryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.of(history));

        TripStatusChangedPayload completed = new TripStatusChangedPayload(tripId, UUID.randomUUID(), riderId,
                UUID.randomUUID(), "ONGOING", "COMPLETED", 6.912, 1140, new BigDecimal("244.60"), null,
                Instant.now());
        service.applyTripStatusChanged(UUID.randomUUID(), completed);
        assertThat(rider.getTotalTrips()).isEqualTo(1);

        TripStatusChangedPayload paid = new TripStatusChangedPayload(tripId, UUID.randomUUID(), riderId,
                UUID.randomUUID(), "COMPLETED", "PAID", 6.912, 1140, new BigDecimal("244.60"), null, Instant.now());
        service.applyTripStatusChanged(UUID.randomUUID(), paid);
        assertThat(rider.getTotalTrips()).isEqualTo(1);
    }
}
