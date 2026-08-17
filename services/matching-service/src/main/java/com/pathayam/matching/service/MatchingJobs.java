package com.pathayam.matching.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class MatchingJobs {

    final MatchingService s;
    final JdbcTemplate db;

    public MatchingJobs(MatchingService s, JdbcTemplate d) {
        this.s = s;
        db = d;
    }

    @Scheduled(fixedDelay = 1000)
    public void dispatch() {
        s.dispatch();
    }

    @Scheduled(fixedDelay = 1000)
    public void expire() {
        var rs = db.queryForList(
                "update match_offers set status='EXPIRED',responded_at=now()"
                        + " where status='OFFERED' and expires_at<=now()"
                        + " returning match_request_id,driver_id");
        for (var r : rs) {
            db.update(
                    "update driver_projection set status='AVAILABLE',reserved_until=null,version=version+1"
                            + " where driver_id=? and status='RESERVED'"
                            + " and (reserved_until is null or reserved_until<=now())",
                    r.get("driver_id"));
            db.update(
                    "update match_requests set next_attempt_at=now() where id=? and status='SEARCHING'",
                    r.get("match_request_id"));
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void release() {
        db.update(
                "update driver_projection set status='AVAILABLE',reserved_until=null,version=version+1"
                        + " where status='RESERVED' and reserved_until<=now()");
    }
}
