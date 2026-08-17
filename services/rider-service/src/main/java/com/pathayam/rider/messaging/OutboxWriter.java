package com.pathayam.rider.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.rider.domain.OutboxMessage;
import com.pathayam.rider.repo.OutboxRepository;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Writes an outbox row in the same transaction as the aggregate change that
 * caused it. The scheduled poller (OutboxPublisher) is the only thing that
 * ever talks to RabbitMQ - this class never publishes directly, which is
 * what makes the write atomic with the database change it describes.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public OutboxWriter(OutboxRepository outboxRepository, ObjectMapper objectMapper) {
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
    }

    public void write(String topic, String eventType, UUID aggregateId, Object payload, UUID correlationId) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            OutboxMessage message = new OutboxMessage(UUID.randomUUID(), aggregateId, topic, eventType, json,
                    correlationId);
            outboxRepository.save(message);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialise outbox payload for topic " + topic, e);
        }
    }
}
