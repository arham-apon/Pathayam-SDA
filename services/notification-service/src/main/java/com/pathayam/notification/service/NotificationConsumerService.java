package com.pathayam.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.notification.amqp.RabbitConfig;
import com.pathayam.notification.events.EventEnvelope;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

/**
 * Consumes platform events from the shared topic exchange and delegates rendering + persistence to
 * {@link NotificationEventProcessor}. Idempotency is guaranteed by the processed_event table (the
 * event id is inserted in the same transaction as the notification rows), so an at-least-once
 * redelivery is a no-op. A concurrent redelivery of the same event id races on that primary key and
 * surfaces as a {@link DataIntegrityViolationException}, which is swallowed here and the AMQP
 * message acked — it is a duplicate, not a failure. Malformed JSON is routed once to the DLQ and
 * never retried. Delivery is simulated; a throwing delivery step never fails the business flow and
 * the AMQP message is always acked.
 */
@Service
public class NotificationConsumerService {

    private static final Logger log = LoggerFactory.getLogger(NotificationConsumerService.class);

    private final ObjectMapper objectMapper;
    private final NotificationEventProcessor processor;
    private final RabbitTemplate rabbitTemplate;

    public NotificationConsumerService(ObjectMapper objectMapper,
                                       NotificationEventProcessor processor,
                                       RabbitTemplate rabbitTemplate) {
        this.objectMapper = objectMapper;
        this.processor = processor;
        this.rabbitTemplate = rabbitTemplate;
    }

    @RabbitListener(queues = {
            "pathayam.notification.ride.matched",
            "pathayam.notification.ride.no_driver_found",
            "pathayam.notification.ride.cancelled",
            "pathayam.notification.trip.status.changed",
            "pathayam.notification.payment.settled",
            "pathayam.notification.notification.requested"
    })
    public void onEvent(Message message, Channel channel) throws Exception {
        long deliveryTag = message.getMessageProperties().getDeliveryTag();
        String routingKey = message.getMessageProperties().getReceivedRoutingKey();
        EventEnvelope envelope;
        try {
            envelope = objectMapper.readValue(message.getBody(), EventEnvelope.class);
        } catch (Exception e) {
            // Malformed JSON is malformed forever: republish once to the DLQ (routing the
            // original routing key to the per-event .dlq), ack, and keep consuming. It is
            // never retried and never consumes a retry slot.
            log.warn("malformed event envelope rejected, routing to DLQ: {}",
                    new String(message.getBody(), StandardCharsets.UTF_8));
            rabbitTemplate.send(RabbitConfig.DLX, routingKey, message);
            channel.basicAck(deliveryTag, false);
            return;
        }

        try {
            processor.process(envelope);
        } catch (DataIntegrityViolationException e) {
            // Concurrent redelivery of the same event id: another consumer already committed the
            // processed_event row. This is a duplicate, not an error — ack and move on.
            log.info("event {} already processed by a concurrent delivery, acking as duplicate",
                    envelope.eventId());
        }

        // Always ack — a notification must never stall the ride flow.
        channel.basicAck(deliveryTag, false);
    }
}
