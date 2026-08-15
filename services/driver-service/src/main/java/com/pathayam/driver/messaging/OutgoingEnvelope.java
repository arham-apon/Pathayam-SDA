package com.pathayam.driver.messaging;

import java.util.UUID;

/**
 * Same wire shape as EventEnvelope, but holds a typed payload object instead
 * of a pre-parsed JsonNode - used only by publishers that go straight to
 * RabbitTemplate instead of through the outbox (see LocationIngestService).
 */
public record OutgoingEnvelope<T>(
        UUID eventId,
        String eventType,
        String occurredAt,
        int version,
        UUID correlationId,
        T payload
) {
}
