package com.pathayam.matching.infra;

import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class ProcessedEvents {

    private final JdbcTemplate db;

    public ProcessedEvents(JdbcTemplate db) {
        this.db = db;
    }

    public boolean first(UUID id) {
        try {
            return db.update("insert into processed_event(event_id) values(?) on conflict do nothing", id) == 1;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }
}
