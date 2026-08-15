package com.pathayam.rider.it;

import com.pathayam.rider.domain.Rider;
import com.pathayam.rider.domain.RideRequest;
import com.pathayam.rider.domain.RideRequestStatus;
import com.pathayam.rider.domain.TripHistoryStatus;
import com.pathayam.rider.domain.VehicleType;
import com.pathayam.rider.messaging.RoutingKeys;
import com.pathayam.rider.repo.RideRequestRepository;
import com.pathayam.rider.repo.RiderRepository;
import com.pathayam.rider.repo.RiderTripHistoryRepository;
import com.pathayam.rider.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Edge case B13: the identical eventId delivered twice must be a no-op the
 * second time. Proven with an observable counter (riders.total_trips) rather
 * than a state that is already naturally idempotent - a duplicate
 * trip.status.changed(COMPLETED) would double-count total_trips without the
 * processed_event guard in RiderEventConsumerService.
 */
class RiderMatchConsumerIT extends AbstractIntegrationTest {

    @Autowired
    private RabbitTemplate rabbitTemplate;
    @Autowired
    private RiderRepository riderRepository;
    @Autowired
    private RideRequestRepository rideRequestRepository;
    @Autowired
    private RiderTripHistoryRepository riderTripHistoryRepository;

    @Test
    void duplicateRideMatchedEventDoesNotDoubleApplyTheMatch() {
        UUID riderId = UUID.randomUUID();
        riderRepository.save(new Rider(riderId, "Rahim", "+8801700000001", "r@test.com", null));

        RideRequest rideRequest = new RideRequest(UUID.randomUUID(), riderId, 23.780636, 90.419325, "Gulshan 1",
                23.750890, 90.393500, "Dhanmondi 27", VehicleType.CAR, new BigDecimal("6.482"),
                new BigDecimal("224.60"));
        rideRequestRepository.save(rideRequest);

        UUID tripId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        Map<String, Object> matchedPayload = new LinkedHashMap<>();
        matchedPayload.put("rideRequestId", rideRequest.getId().toString());
        matchedPayload.put("riderId", riderId.toString());
        matchedPayload.put("driverId", driverId.toString());
        matchedPayload.put("tripId", tripId.toString());
        matchedPayload.put("vehicleType", "CAR");
        matchedPayload.put("matchedAt", Instant.now().toString());
        matchedPayload.put("pickupLatitude", 23.780636);
        matchedPayload.put("pickupLongitude", 90.419325);
        matchedPayload.put("dropoffLatitude", 23.750890);
        matchedPayload.put("dropoffLongitude", 90.393500);
        matchedPayload.put("estimatedDistanceKm", 6.482);
        matchedPayload.put("estimatedFare", "224.60");
        publish(RoutingKeys.RIDE_MATCHED, "ride.matched", UUID.randomUUID(), matchedPayload);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(rideRequestRepository.findById(rideRequest.getId()).orElseThrow().getStatus())
                        .isEqualTo(RideRequestStatus.MATCHED));

        // Same eventId published twice: a COMPLETED status change that, if double-applied, would double-count.
        UUID completedEventId = UUID.randomUUID();
        Map<String, Object> completedPayload = new LinkedHashMap<>();
        completedPayload.put("tripId", tripId.toString());
        completedPayload.put("rideRequestId", rideRequest.getId().toString());
        completedPayload.put("riderId", riderId.toString());
        completedPayload.put("driverId", driverId.toString());
        completedPayload.put("previousStatus", "ONGOING");
        completedPayload.put("status", "COMPLETED");
        completedPayload.put("distanceKm", 6.912);
        completedPayload.put("durationSeconds", 1140);
        completedPayload.put("fare", "244.60");
        completedPayload.put("cancellationFee", null);
        completedPayload.put("changedAt", Instant.now().toString());
        publish(RoutingKeys.TRIP_STATUS_CHANGED, "trip.status.changed", completedEventId, completedPayload);
        publish(RoutingKeys.TRIP_STATUS_CHANGED, "trip.status.changed", completedEventId, completedPayload);

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(riderTripHistoryRepository.findById(tripId).orElseThrow().getStatus())
                        .isEqualTo(TripHistoryStatus.COMPLETED));

        // give the duplicate delivery time to arrive and be dropped by the idempotency guard
        await().pollDelay(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(4)).untilAsserted(() ->
                assertThat(riderRepository.findById(riderId).orElseThrow().getTotalTrips()).isEqualTo(1));
    }

    private void publish(String routingKey, String eventType, UUID eventId, Map<String, Object> payload) {
        Map<String, Object> envelope = Map.of(
                "eventId", eventId.toString(),
                "eventType", eventType,
                "occurredAt", Instant.now().toString(),
                "version", 1,
                "correlationId", UUID.randomUUID().toString(),
                "payload", payload
        );
        rabbitTemplate.convertAndSend(RoutingKeys.EXCHANGE, routingKey, envelope);
    }
}
