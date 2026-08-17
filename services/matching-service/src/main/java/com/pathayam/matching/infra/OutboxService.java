package com.pathayam.matching.infra;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxService {

    private final JdbcTemplate db;
    private final Json json;

    public OutboxService(JdbcTemplate db, Json json) {
        this.db = db;
        this.json = json;
    }

    @Transactional
    public void add(UUID aggregate, String routingKey, String type, UUID correlation, Object payload) {
        db.update(
                "insert into outbox(id,aggregate_id,topic,event_type,payload,correlation_id) values(?,?,?,?,?::jsonb,?)",
                UUID.randomUUID(), aggregate, routingKey, type, json.write(payload), correlation);
    }
}
