package com.pathayam.matching.infra;

import java.time.Instant;
import java.util.UUID;

public record Event(
        UUID eventId,
        String eventType,
        Instant occurredAt,
        int version,
        UUID correlationId,
        Object payload) {}
