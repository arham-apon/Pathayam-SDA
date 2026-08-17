package com.pathayam.driver.messaging;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

public record EventEnvelope(
        UUID eventId,
        String eventType,
        String occurredAt,
        int version,
        UUID correlationId,
        JsonNode payload
) {
}
