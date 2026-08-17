package com.pathayam.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pathayam.notification.domain.Notification;
import com.pathayam.notification.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@ContextConfiguration(initializers = NotificationTestInitializer.class)
class NotificationConsumerIT {

    @Autowired
    RabbitTemplate rabbitTemplate;
    @Autowired
    NotificationRepository notificationRepository;
    @Autowired
    ObjectMapper objectMapper;

    static final String EXCHANGE = "pathayam.events";
    static final String ROUTING_KEY = "pathayam.ride.matched";

    @BeforeEach
    void clean() {
        notificationRepository.deleteAll();
    }

    private ObjectNode rideMatchedPayload(UUID riderId, UUID driverId) {
        ObjectNode p = objectMapper.createObjectNode();
        p.put("rideRequestId", UUID.randomUUID().toString());
        p.put("riderId", riderId.toString());
        p.put("driverId", driverId.toString());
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

    private ObjectNode envelope(UUID eventId, String eventType, ObjectNode payload) {
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", eventType);
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("version", 1);
        envelope.put("correlationId", UUID.randomUUID().toString());
        envelope.set("payload", payload);
        return envelope;
    }

    private void publish(ObjectNode body) throws Exception {
        rabbitTemplate.convertAndSend(EXCHANGE, ROUTING_KEY, objectMapper.writeValueAsBytes(body));
    }

    @Test
    void rideMatchedCreatesTwoRows() throws Exception {
        UUID riderId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        publish(envelope(UUID.randomUUID(), "ride.matched", rideMatchedPayload(riderId, driverId)));

        await().atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(notificationRepository.count()).isEqualTo(2));
        assertThat(notificationRepository.findAll())
                .extracting(Notification::getUserId)
                .containsExactlyInAnyOrder(riderId, driverId);
    }

    @Test
    void sameEventIdDeliveredTwiceIsANoOp() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        ObjectNode envelope = envelope(eventId, "ride.matched", rideMatchedPayload(riderId, driverId));

        publish(envelope);
        publish(envelope);

        await().atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(notificationRepository.count()).isEqualTo(2));
        assertThat(notificationRepository.count()).isEqualTo(2);
    }
}
