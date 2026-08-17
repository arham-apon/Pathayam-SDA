package com.pathayam.matching.web;

import com.pathayam.matching.security.Identity;
import com.pathayam.matching.service.MatchingService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/matching")
public class MatchingController {

    final MatchingService s;
    final Identity id;
    final JdbcTemplate db;

    public MatchingController(MatchingService s, Identity i, JdbcTemplate d) {
        this.s = s;
        id = i;
        db = d;
    }

    @PostMapping("/offers/{offerId}/accept")
    public Map<String, Object> accept(@PathVariable UUID offerId, HttpServletRequest r) {
        return s.accept(offerId, id.id(r));
    }

    @PostMapping("/offers/{offerId}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reject(@PathVariable UUID offerId, HttpServletRequest r) {
        s.reject(offerId, id.id(r));
    }

    @GetMapping("/offers/mine")
    public List<Map<String, Object>> mine(HttpServletRequest r) {
        return db.queryForList(
                "select * from match_offers where driver_id=? and status='OFFERED' order by expires_at",
                id.id(r));
    }

    @GetMapping("/drivers/available")
    public List<Map<String, Object>> drivers() {
        return db.queryForList("select * from driver_projection where status='AVAILABLE'");
    }

    @GetMapping("/requests/{id}")
    public Map<String, Object> req(@PathVariable UUID id) {
        return db.queryForMap("select * from match_requests where id=?", id);
    }

    @PostMapping("/requests/{id}/retry")
    public void retry(@PathVariable UUID id) {
        db.update(
                "update match_requests set status='SEARCHING',attempts=0,next_attempt_at=now()"
                        + " where id=? and status='NO_DRIVER_FOUND'",
                id);
    }
}
