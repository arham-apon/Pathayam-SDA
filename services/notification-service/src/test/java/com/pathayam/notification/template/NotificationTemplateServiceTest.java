package com.pathayam.notification.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pathayam.notification.events.EventEnvelope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class NotificationTemplateServiceTest {

    private ObjectMapper objectMapper;
    private NotificationTemplateService service;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        service = new NotificationTemplateService(objectMapper);
    }

    private EventEnvelope envelope(String eventType, JsonNode payload) {
        return new EventEnvelope(UUID.randomUUID(), eventType, Instant.now(), 1,
                UUID.randomUUID(), payload);
    }

    private ObjectNode rideMatchedPayload() {
        ObjectNode p = objectMapper.createObjectNode();
        p.put("rideRequestId", UUID.randomUUID().toString());
        p.put("riderId", UUID.randomUUID().toString());
        p.put("driverId", UUID.randomUUID().toString());
        p.put("tripId", UUID.randomUUID().toString());
        p.put("vehicleType", "CAR");
        p.put("matchedAt", Instant.now().toString());
        p.put("pickupLatitude", 23.78);
        p.put("pickupLongitude", 90.41);
        p.put("dropoffLatitude", 23.75);
        p.put("dropoffLongitude", 90.39);
        p.put("estimatedDistanceKm", 6.482);
        p.put("estimatedFare", "222.60");
        return p;
    }

    @Test
    void rideMatchedProducesTwoRows() {
        List<NotificationTemplateService.RenderedNotification> rows =
                service.render(envelope("ride.matched", rideMatchedPayload()));
        assertThat(rows).hasSize(2);
        assertThat(rows).extracting(NotificationTemplateService.RenderedNotification::title)
                .containsExactlyInAnyOrder("Driver on the way", "New trip assigned");
    }

    @Test
    void unknownEventTypeProducesNoRows() {
        assertThat(service.render(envelope("some.unknown", objectMapper.createObjectNode())))
                .isEmpty();
    }

    @Test
    void tripStatusWithNoTemplateProducesNoRows() {
        ObjectNode p = objectMapper.createObjectNode();
        p.put("tripId", UUID.randomUUID().toString());
        p.put("rideRequestId", UUID.randomUUID().toString());
        p.put("riderId", UUID.randomUUID().toString());
        p.put("driverId", UUID.randomUUID().toString());
        p.put("previousStatus", "MATCHED");
        p.put("status", "PAID");
        p.put("distanceKm", 0.0);
        p.put("durationSeconds", 0);
        p.putNull("fare");
        p.putNull("cancellationFee");
        p.put("changedAt", Instant.now().toString());
        assertThat(service.render(envelope("trip.status.changed", p))).isEmpty();
    }

    @Test
    void completedTripWithNullFareRendersWithoutNpe() {
        ObjectNode p = objectMapper.createObjectNode();
        p.put("tripId", UUID.randomUUID().toString());
        p.put("rideRequestId", UUID.randomUUID().toString());
        p.put("riderId", UUID.randomUUID().toString());
        p.put("driverId", UUID.randomUUID().toString());
        p.put("previousStatus", "ONGOING");
        p.put("status", "COMPLETED");
        p.put("distanceKm", 0.0);
        p.put("durationSeconds", 0);
        p.putNull("fare");
        p.putNull("cancellationFee");
        p.put("changedAt", Instant.now().toString());
        List<NotificationTemplateService.RenderedNotification> rows =
                service.render(envelope("trip.status.changed", p));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).body()).doesNotContain("null").contains("Fare BDT");
    }

    @Test
    void cancelledTripWithoutFeeOmitsFeeSentence() {
        ObjectNode p = objectMapper.createObjectNode();
        p.put("tripId", UUID.randomUUID().toString());
        p.put("rideRequestId", UUID.randomUUID().toString());
        p.put("riderId", UUID.randomUUID().toString());
        p.put("driverId", UUID.randomUUID().toString());
        p.put("previousStatus", "ONGOING");
        p.put("status", "CANCELLED_BY_RIDER");
        p.put("distanceKm", 0.0);
        p.put("durationSeconds", 0);
        p.putNull("fare");
        p.putNull("cancellationFee");
        p.put("changedAt", Instant.now().toString());
        List<NotificationTemplateService.RenderedNotification> rows =
                service.render(envelope("trip.status.changed", p));
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).body()).isEqualTo("The trip was cancelled.");
    }
}
