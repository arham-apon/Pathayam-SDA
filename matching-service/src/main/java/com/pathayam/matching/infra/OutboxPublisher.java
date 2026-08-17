package com.pathayam.matching.infra;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class OutboxPublisher {

    private final JdbcTemplate db;
    private final RabbitTemplate rabbit;
    private final ObjectMapper om;

    public OutboxPublisher(JdbcTemplate db, RabbitTemplate rabbit, ObjectMapper om) {
        this.db = db;
        this.rabbit = rabbit;
        this.om = om;
    }

    @Scheduled(fixedDelay = 500)
    public void publish() {
        List<Map<String, Object>> rows = db.queryForList(
                "select id,topic,event_type,payload,correlation_id from outbox"
                        + " where published_at is null order by created_at limit 50"
                        + " for update skip locked");
        for (var r : rows) {
            UUID id = (UUID) r.get("id");
            String envelope = buildEnvelope(r);
            rabbit.convertAndSend(RabbitConfig.EX, (String) r.get("topic"), envelope, m -> {
                m.getMessageProperties().setContentType("application/json");
                m.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                return m;
            });
            db.update("update outbox set published_at=now() where id=? and published_at is null", id);
        }
    }

    private String buildEnvelope(Map<String, Object> row) {
        try {
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("eventId", UUID.randomUUID().toString());
            envelope.put("eventType", row.get("event_type"));
            envelope.put("occurredAt", Instant.now().toString());
            envelope.put("version", 1);
            envelope.put("correlationId", row.get("correlation_id").toString());
            envelope.put("payload", om.readTree(row.get("payload").toString()));
            return om.writeValueAsString(envelope);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to build event envelope", e);
        }
    }
}
