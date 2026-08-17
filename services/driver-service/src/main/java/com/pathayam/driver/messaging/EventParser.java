package com.pathayam.driver.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

@Component
public class EventParser {

    private final ObjectMapper objectMapper;

    public EventParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public <T> ParsedEvent<T> parse(byte[] body, Class<T> payloadType) throws IOException {
        JsonNode root = objectMapper.readTree(body);
        String eventIdText = root.path("eventId").asText(null);
        if (eventIdText == null) {
            throw new IllegalArgumentException("Event envelope is missing eventId");
        }
        UUID eventId = UUID.fromString(eventIdText);
        String eventType = root.path("eventType").asText(null);
        JsonNode payloadNode = root.path("payload");
        T payload = objectMapper.treeToValue(payloadNode, payloadType);
        return new ParsedEvent<>(eventId, eventType, payload);
    }

    public record ParsedEvent<T>(UUID eventId, String eventType, T payload) {
    }
}
