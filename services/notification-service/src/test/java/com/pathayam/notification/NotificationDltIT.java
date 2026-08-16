package com.pathayam.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.pathayam.notification.domain.Notification;
import com.pathayam.notification.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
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
class NotificationDltIT {

    @Autowired
    RabbitTemplate rabbitTemplate;
    @Autowired
    NotificationRepository notificationRepository;
    @Autowired
    ObjectMapper objectMapper;

    static final String EXCHANGE = "pathayam.events";
    static final String ROUTING_KEY = "pathayam.ride.matched";
    static final String DLQ = "pathayam.notification.ride.matched.dlq";

    @BeforeEach
    void clean() {
        notificationRepository.deleteAll();
    }

    @Test
    void malformedJsonGoesToDlqAndQueueKeepsConsuming() throws Exception {
        // 1. Malformed JSON on the queue -> routed to the DLQ, not retried.
        Message bad = MessageBuilder.withBody("this is not json {".getBytes())
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .build();
        rabbitTemplate.send(EXCHANGE, ROUTING_KEY, bad);

        await().atMost(15, TimeUnit.SECONDS).untilAsserted(() -> {
            Message dlqMessage = rabbitTemplate.receive(DLQ, 500);
            assertThat(dlqMessage).isNotNull();
        });

        // 2. A subsequent valid message is still consumed normally.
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

        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("eventId", UUID.randomUUID().toString());
        envelope.put("eventType", "ride.matched");
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("version", 1);
        envelope.put("correlationId", UUID.randomUUID().toString());
        envelope.set("payload", p);
        rabbitTemplate.convertAndSend(EXCHANGE, ROUTING_KEY, objectMapper.writeValueAsBytes(envelope));

        await().atMost(15, TimeUnit.SECONDS)
                .untilAsserted(() -> assertThat(notificationRepository.count()).isEqualTo(2));
    }
}
