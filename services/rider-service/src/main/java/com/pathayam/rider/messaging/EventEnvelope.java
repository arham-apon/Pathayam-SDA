package com.pathayam.rider.messaging;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.UUID;

/** The frozen envelope wrapping every message on every routing key (CONTRACTS.md §7.1). */
public record EventEnvelope(
        UUID eventId,
        String eventType,
        String occurredAt,
        int version,
        UUID correlationId,
        JsonNode payload
) {
}
