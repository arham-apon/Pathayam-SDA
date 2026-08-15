package com.pathayam.driver.service;

import com.pathayam.driver.config.DriverProperties;
import com.pathayam.driver.domain.*;
import com.pathayam.driver.messaging.OutboxWriter;
import com.pathayam.driver.messaging.payload.DriverAvailabilityChangedPayload;
import com.pathayam.driver.messaging.payload.PaymentSettledPayload;
import com.pathayam.driver.messaging.payload.RideMatchedPayload;
import com.pathayam.driver.messaging.payload.TripStatusChangedPayload;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.repo.DriverTripHistoryRepository;
import com.pathayam.driver.repo.ProcessedEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DriverEventConsumerServiceTest {

    @Mock
    private ProcessedEventRepository processedEventRepository;
    @Mock
    private DriverRepository driverRepository;
    @Mock
    private DriverTripHistoryRepository driverTripHistoryRepository;
    @Mock
    private OutboxWriter outboxWriter;
    @Mock
    private DriverEventPayloadFactory payloadFactory;

    private DriverEventConsumerService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        DriverProperties properties = new DriverProperties();
        properties.setEarningsShare(new BigDecimal("0.80"));
        service = new DriverEventConsumerService(processedEventRepository, driverRepository,
                driverTripHistoryRepository, outboxWriter, payloadFactory, properties);
        when(processedEventRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(driverRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(driverTripHistoryRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(payloadFactory.buildAvailabilityChanged(any())).thenReturn(
                new DriverAvailabilityChangedPayload(UUID.randomUUID(), "AVAILABLE", "CAR", 4.5, 1.0, Instant.now()));
    }

    @Test
    void rideMatchedForADriverAlreadyBusyOnAnotherTripDoesNotOverwrite() {
        // edge case B44
        UUID driverId = UUID.randomUUID();
        UUID existingTrip = UUID.randomUUID();
        UUID newTrip = UUID.randomUUID();
        Driver driver = new Driver(driverId, "Karim", "+880171", "k@test.com", "DL-1");
        driver.verify(VerificationStatus.VERIFIED);
        driver.goAvailable();
        driver.assignTrip(existingTrip);
        when(driverRepository.findByIdForUpdate(driverId)).thenReturn(Optional.of(driver));

        RideMatchedPayload payload = new RideMatchedPayload(UUID.randomUUID(), UUID.randomUUID(), driverId, newTrip,
                "CAR", Instant.now(), 23.78, 90.42, 23.75, 90.39, 6.482, new BigDecimal("224.60"));
        service.applyRideMatched(UUID.randomUUID(), payload);

        assertThat(driver.getActiveTripId()).isEqualTo(existingTrip);
        verifyNoInteractions(driverTripHistoryRepository);
    }

    @Test
    void totalTripsIncrementedExactlyOnceAcrossCompletedThenPaid() {
        // edge case B46
        UUID driverId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();
        Driver driver = new Driver(driverId, "Karim", "+880171", "k@test.com", "DL-1");
        driver.verify(VerificationStatus.VERIFIED);
        driver.goAvailable();
        driver.assignTrip(tripId);
        when(driverRepository.findByIdForUpdate(driverId)).thenReturn(Optional.of(driver));
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        DriverTripHistory history = new DriverTripHistory(tripId, driverId, UUID.randomUUID(),
                TripHistoryStatus.ONGOING);
        when(driverTripHistoryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.of(history));

        TripStatusChangedPayload completed = new TripStatusChangedPayload(tripId, UUID.randomUUID(),
                UUID.randomUUID(), driverId, "ONGOING", "COMPLETED", 6.9, 1140, new BigDecimal("244.60"), null,
                Instant.now());
        service.applyTripStatusChanged(UUID.randomUUID(), completed);
        assertThat(driver.getTotalTrips()).isEqualTo(1);
        assertThat(driver.getAvailability()).isEqualTo(Availability.AVAILABLE);

        TripStatusChangedPayload paid = new TripStatusChangedPayload(tripId, UUID.randomUUID(), UUID.randomUUID(),
                driverId, "COMPLETED", "PAID", 6.9, 1140, new BigDecimal("244.60"), null, Instant.now());
        service.applyTripStatusChanged(UUID.randomUUID(), paid);
        assertThat(driver.getTotalTrips()).isEqualTo(1);
    }

    @Test
    void driverFreedTwiceStaysAvailableAndPublishesOnlyOnce() {
        // edge case B47
        UUID driverId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();
        Driver driver = new Driver(driverId, "Karim", "+880171", "k@test.com", "DL-1");
        driver.verify(VerificationStatus.VERIFIED);
        driver.goAvailable();
        driver.assignTrip(tripId);
        when(driverRepository.findByIdForUpdate(driverId)).thenReturn(Optional.of(driver));
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        DriverTripHistory history = new DriverTripHistory(tripId, driverId, UUID.randomUUID(),
                TripHistoryStatus.ONGOING);
        when(driverTripHistoryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.of(history));

        TripStatusChangedPayload completed = new TripStatusChangedPayload(tripId, UUID.randomUUID(),
                UUID.randomUUID(), driverId, "ONGOING", "COMPLETED", 6.9, 1140, new BigDecimal("244.60"), null,
                Instant.now());
        service.applyTripStatusChanged(UUID.randomUUID(), completed);

        // replay of the same terminal transition under a different eventId (simulating duplicate delivery
        // past the idempotency guard) - driver is already AVAILABLE with no active trip, so freeing must be a no-op
        TripStatusChangedPayload replay = new TripStatusChangedPayload(tripId, UUID.randomUUID(), UUID.randomUUID(),
                driverId, "COMPLETED", "COMPLETED", 6.9, 1140, new BigDecimal("244.60"), null, Instant.now());
        service.applyTripStatusChanged(UUID.randomUUID(), replay);

        assertThat(driver.getAvailability()).isEqualTo(Availability.AVAILABLE);
        verify(outboxWriter, times(1)).write(eq("pathayam.driver.availability.changed"),
                eq("driver.availability.changed"), eq(driverId), any(), any());
    }

    @Test
    void refundDebitsExactlyThePreviouslyCreditedAmountAndNeverGoesNegative() {
        // edge case B50
        UUID driverId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();
        Driver driver = new Driver(driverId, "Karim", "+880171", "k@test.com", "DL-1");
        driver.creditEarnings(new BigDecimal("50.00")); // less than what this trip credited, to prove clamping too
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        DriverTripHistory history = new DriverTripHistory(tripId, driverId, UUID.randomUUID(),
                TripHistoryStatus.COMPLETED);
        history.applyPaymentSucceeded(new BigDecimal("244.60"), new BigDecimal("195.68"));
        when(driverTripHistoryRepository.findByIdForUpdate(tripId)).thenReturn(Optional.of(history));

        PaymentSettledPayload refund = new PaymentSettledPayload(UUID.randomUUID(), tripId, UUID.randomUUID(),
                driverId, new BigDecimal("244.60"), "BDT", "REFUNDED", "MOCK_CARD", Instant.now());
        service.applyPaymentSettled(UUID.randomUUID(), refund);

        assertThat(driver.getLifetimeEarnings()).isEqualByComparingTo("0.00"); // clamped, never negative
        assertThat(history.getDriverEarnings()).isEqualByComparingTo("0.00");
    }
}
