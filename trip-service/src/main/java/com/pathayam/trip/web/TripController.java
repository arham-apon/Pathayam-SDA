package com.pathayam.trip.web;

import com.pathayam.trip.security.Identity;
import com.pathayam.trip.service.TripService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/trips")
public class TripController {

    final TripService s;
    final Identity id;
    final JdbcTemplate db;

    public TripController(TripService s, Identity i, JdbcTemplate d) {
        this.s = s;
        id = i;
        db = d;
    }

    @GetMapping("/{id}")
    public Map<String, Object> one(@PathVariable UUID id, HttpServletRequest r) {
        var t = db.queryForMap("select * from trips where id=?", id);
        UUID c = this.id.id(r);
        if (!c.equals(t.get("rider_id")) && !c.equals(t.get("driver_id")))
            throw new Errors.ApiException(HttpStatus.NOT_FOUND, "Trip not found");
        return t;
    }

    @GetMapping("/mine")
    public List<Map<String, Object>> mine(HttpServletRequest r) {
        UUID c = id.id(r);
        return db.queryForList(
                "select * from trips where rider_id=? or driver_id=? order by matched_at desc", c, c);
    }

    @GetMapping("/{id}/history")
    public List<Map<String, Object>> history(@PathVariable UUID id, HttpServletRequest r) {
        one(id, r);
        return db.queryForList("select * from trip_status_history where trip_id=? order by changed_at", id);
    }

    @GetMapping("/{id}/route")
    public List<Map<String, Object>> route(@PathVariable UUID id, HttpServletRequest r) {
        one(id, r);
        return db.queryForList("select * from trip_route_points where trip_id=? order by recorded_at", id);
    }

    @PostMapping("/{id}/arrive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void arrive(@PathVariable UUID id, HttpServletRequest r) {
        s.arrive(id, r);
    }

    @PostMapping("/{id}/start")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void start(@PathVariable UUID id, HttpServletRequest r) {
        s.start(id, r);
    }

    @PostMapping("/{id}/complete")
    public Map<String, Object> complete(@PathVariable UUID id, HttpServletRequest r) {
        return s.complete(id, r);
    }

    @PostMapping("/{id}/cancel")
    public void cancel(@PathVariable UUID id, @RequestBody Map<String, String> b, HttpServletRequest r) {
        s.cancel(id, b.get("reason"), r);
    }

    @PostMapping("/{id}/route-points")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void route(@PathVariable UUID id,
            @RequestBody Map<String, List<Map<String, Object>>> b,
            HttpServletRequest r) {
        s.route(id, b.getOrDefault("points", List.of()), r);
    }

    @PostMapping("/{id}/rate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rate(@PathVariable UUID id, @RequestBody Map<String, Object> b, HttpServletRequest r) {
        s.rate(id, ((Number) b.get("score")).intValue(), (String) b.get("comment"), r);
    }

    @GetMapping("/{id}/rating")
    public List<Map<String, Object>> rating(@PathVariable UUID id, HttpServletRequest r) {
        one(id, r);
        return db.queryForList("select * from trip_ratings where trip_id=?", id);
    }
}
