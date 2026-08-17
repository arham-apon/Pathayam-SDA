package com.pathayam.trip.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.pathayam.trip.domain.Geo;
import com.pathayam.trip.domain.TripStateMachine;
import com.pathayam.trip.domain.TripStatus;
import com.pathayam.trip.infra.Json;
import com.pathayam.trip.infra.OutboxService;
import com.pathayam.trip.infra.ProcessedEvents;
import com.pathayam.trip.security.Identity;
import com.pathayam.trip.web.Errors.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TripService {

    private static final Logger log = LoggerFactory.getLogger(TripService.class);

    final JdbcTemplate db;
    final Json json;
    final ProcessedEvents pe;
    final OutboxService out;
    final TripStateMachine sm;
    final Identity identity;

    public TripService(JdbcTemplate db, Json json, ProcessedEvents pe,
            OutboxService out, TripStateMachine sm, Identity identity) {
        this.db = db;
        this.json = json;
        this.pe = pe;
        this.out = out;
        this.sm = sm;
        this.identity = identity;
    }

    @Transactional
    public void event(String raw) {
        JsonNode e = json.read(raw, JsonNode.class);
        if (!pe.first(UUID.fromString(e.get("eventId").asText()))) return;
        JsonNode x = e.get("payload");
        String type = e.get("eventType").asText();
        switch (type) {
            case "ride.matched"    -> matched(x);
            case "ride.cancelled"  -> cancelled(x);
            case "payment.settled" -> payment(x);
        }
    }

    void matched(JsonNode x) {
        UUID id = UUID.fromString(x.get("tripId").asText());
        int n = db.update(
                "insert into trips(id,ride_request_id,rider_id,driver_id,status,"
                        + "pickup_latitude,pickup_longitude,dropoff_latitude,dropoff_longitude,"
                        + "estimated_distance_km,estimated_fare,distance_km,matched_at)"
                        + " values(?,?,?,?,?,?,?,?,?,?,?,0,now()) on conflict do nothing",
                id,
                UUID.fromString(x.get("rideRequestId").asText()),
                UUID.fromString(x.get("riderId").asText()),
                UUID.fromString(x.get("driverId").asText()),
                "MATCHED",
                x.get("pickupLatitude").asDouble(),
                x.get("pickupLongitude").asDouble(),
                x.get("dropoffLatitude").asDouble(),
                x.get("dropoffLongitude").asDouble(),
                x.get("estimatedDistanceKm").decimalValue(),
                x.get("estimatedFare").decimalValue());
        if (n == 1) {
            // Write initial status history
            db.update(
                    "insert into trip_status_history(trip_id,from_status,to_status,actor_id,actor_role,reason)"
                            + " values(?,?,?,?,?,?)",
                    id, null, "MATCHED", null, "SYSTEM", "Trip created from ride.matched event");
            // Publish trip.status.changed for MATCHED
            var ev = new LinkedHashMap<String, Object>();
            ev.put("tripId", id);
            ev.put("rideRequestId", UUID.fromString(x.get("rideRequestId").asText()));
            ev.put("riderId", UUID.fromString(x.get("riderId").asText()));
            ev.put("driverId", UUID.fromString(x.get("driverId").asText()));
            ev.put("status", "MATCHED");
            ev.put("previousStatus", null);
            ev.put("distanceKm", BigDecimal.ZERO.setScale(3));
            ev.put("durationSeconds", 0);
            ev.put("fare", null);
            ev.put("cancellationFee", null);
            out.add(id, "pathayam.trip.status.changed", "trip.status.changed", UUID.randomUUID(), ev);
        }
    }

    void cancelled(JsonNode x) {
        UUID rid = UUID.fromString(x.get("rideRequestId").asText());
        var rs = db.queryForList("select * from trips where ride_request_id=?", rid);
        if (rs.isEmpty() || !"MATCHED".equals(rs.get(0).get("status"))) {
            if (!rs.isEmpty()) {
                log.warn("ride.cancelled for trip {} but status is {}, ignoring",
                        rs.get(0).get("id"), rs.get(0).get("status"));
            }
            return;
        }
        UUID id = (UUID) rs.get(0).get("id");
        transition(id, "CANCELLED_BY_RIDER", null, "SYSTEM", "RIDER_CHANGED_MIND", null);
    }

    @Transactional
    public void arrive(UUID id, HttpServletRequest req) {
        UUID caller = identity.id(req);
        var t = lock(id);
        checkDriver(t, caller);
        transition(id, "DRIVER_ARRIVED", caller, "DRIVER", null, null);
        db.update("update trips set arrived_at=now() where id=?", id);
    }

    @Transactional
    public void start(UUID id, HttpServletRequest req) {
        UUID caller = identity.id(req);
        var t = lock(id);
        checkDriver(t, caller);
        transition(id, "ONGOING", caller, "DRIVER", null, null);
        db.update("update trips set started_at=now() where id=?", id);
    }

    @Transactional
    public Map<String, Object> complete(UUID id, HttpServletRequest req) {
        UUID caller = identity.id(req);
        var t = lock(id);
        checkDriver(t, caller);
        if (!"ONGOING".equals(t.get("status")))
            throw new ApiException(HttpStatus.CONFLICT, "Cannot complete a trip that is not in ONGOING");
        Instant start = t.get("started_at") == null
                ? null
                : ((java.sql.Timestamp) t.get("started_at")).toInstant();
        Instant end = Instant.now();
        long sec = start == null ? 0 : Math.max(0, Duration.between(start, end).getSeconds());
        BigDecimal dist = (BigDecimal) t.get("distance_km");
        if (dist.compareTo(BigDecimal.ZERO) == 0 && t.get("estimated_distance_km") != null) {
            dist = ((BigDecimal) t.get("estimated_distance_km")).setScale(3, RoundingMode.HALF_UP);
        }
        db.update("update trips set ended_at=?,duration_seconds=?,distance_km=?,status='COMPLETED',version=version+1 where id=?",
                end, sec, dist, id);
        db.update(
                "insert into trip_status_history(trip_id,from_status,to_status,actor_id,actor_role,reason)"
                        + " values(?,?,?,?,?,?)",
                id, "ONGOING", "COMPLETED", caller, "DRIVER", null);
        var ev = new LinkedHashMap<String, Object>();
        ev.put("tripId", id);
        ev.put("rideRequestId", t.get("ride_request_id"));
        ev.put("riderId", t.get("rider_id"));
        ev.put("driverId", t.get("driver_id"));
        ev.put("status", "COMPLETED");
        ev.put("previousStatus", "ONGOING");
        ev.put("distanceKm", dist);
        ev.put("durationSeconds", sec);
        ev.put("fare", null);
        ev.put("cancellationFee", null);
        out.add(id, "pathayam.trip.status.changed", "trip.status.changed", UUID.randomUUID(), ev);
        return db.queryForMap("select * from trips where id=?", id);
    }

    @Transactional
    public void cancel(UUID id, String reason, HttpServletRequest req) {
        UUID caller = identity.id(req);
        var t = lock(id);
        boolean rider = caller.equals(t.get("rider_id"));
        boolean driver = caller.equals(t.get("driver_id"));
        if (!rider && !driver) throw new ApiException(HttpStatus.NOT_FOUND, "Trip not found");
        String target = rider ? "CANCELLED_BY_RIDER" : "CANCELLED_BY_DRIVER";
        BigDecimal fee = rider
                && (t.get("status").equals("DRIVER_ARRIVED") || t.get("status").equals("ONGOING"))
                ? new BigDecimal("30.00")
                : null;
        transition(id, target, caller, rider ? "RIDER" : "DRIVER", reason, fee);
    }

    @Transactional
    public void route(UUID id, List<Map<String, Object>> points, HttpServletRequest req) {
        UUID caller = identity.id(req);
        if (points.size() > 100) throw new ApiException(HttpStatus.BAD_REQUEST, "Maximum 100 route points");
        var t = lock(id);
        checkDriver(t, caller);
        if (!"ONGOING".equals(t.get("status")))
            throw new ApiException(HttpStatus.CONFLICT, "Route points are allowed only while ONGOING");
        points.sort(Comparator.comparing(x -> Instant.parse((String) x.get("recordedAt"))));
        var last = db.queryForList(
                "select latitude,longitude,recorded_at from trip_route_points where trip_id=? order by recorded_at desc limit 1",
                id);
        Map<String, Object> prev = last.isEmpty() ? null : Map.of(
                "lat", ((Number) last.get(0).get("latitude")).doubleValue(),
                "lon", ((Number) last.get(0).get("longitude")).doubleValue(),
                "at", ((java.sql.Timestamp) last.get(0).get("recorded_at")).toInstant());
        double total = ((BigDecimal) t.get("distance_km")).doubleValue();
        for (var x : points) {
            Instant at = Instant.parse((String) x.get("recordedAt"));
            if (prev != null && !at.isAfter((Instant) prev.get("at"))) continue;
            double lat = ((Number) x.get("latitude")).doubleValue();
            double lon = ((Number) x.get("longitude")).doubleValue();
            boolean accept = true;
            if (prev != null) {
                double km = Geo.km((double) prev.get("lat"), (double) prev.get("lon"), lat, lon);
                double hours = Math.max(0.001,
                        Duration.between((Instant) prev.get("at"), at).toMillis() / 3600000d);
                if (km / hours > 200) {
                    accept = false;
                } else {
                    total += km;
                }
            }
            if (accept) {
                db.update("insert into trip_route_points(trip_id,latitude,longitude,recorded_at) values(?,?,?,?)",
                        id, lat, lon, at);
                // Only a point we trusted becomes the anchor for the next measurement.
                // Advancing on a rejected spike moves the trip to where the bad fix put
                // it, and the next plausible-looking reading bills the whole way back.
                prev = Map.of("lat", lat, "lon", lon, "at", at);
            }
        }
        db.update("update trips set distance_km=?,version=version+1 where id=?",
                BigDecimal.valueOf(total).setScale(3, RoundingMode.HALF_UP), id);
    }

    @Transactional
    public void rate(UUID id, int score, String comment, HttpServletRequest req) {
        if (score < 1 || score > 5 || (comment != null && comment.length() > 500))
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid rating");
        UUID caller = identity.id(req);
        var t = lock(id);
        boolean rider = caller.equals(t.get("rider_id"));
        boolean driver = caller.equals(t.get("driver_id"));
        if (!rider && !driver) throw new ApiException(HttpStatus.NOT_FOUND, "Trip not found");
        if (!Set.of("COMPLETED", "PAID", "PAYMENT_FAILED").contains(t.get("status")))
            throw new ApiException(HttpStatus.CONFLICT, "Trip cannot be rated in current status");
        String dir = rider ? "RIDER_TO_DRIVER" : "DRIVER_TO_RIDER";
        try {
            db.update(
                    "insert into trip_ratings(id,trip_id,rater_id,ratee_id,direction,score,comment) values(?,?,?,?,?,?,?)",
                    UUID.randomUUID(), id, caller,
                    rider ? t.get("driver_id") : t.get("rider_id"),
                    dir, score, comment);
        } catch (Exception e) {
            throw new ApiException(HttpStatus.CONFLICT, "Rating already exists");
        }
        var ratingPayload = new LinkedHashMap<String, Object>();
        ratingPayload.put("tripId", id);
        ratingPayload.put("raterId", caller);
        ratingPayload.put("rateeId", rider ? t.get("driver_id") : t.get("rider_id"));
        ratingPayload.put("direction", dir);
        ratingPayload.put("score", score);
        ratingPayload.put("comment", comment);
        ratingPayload.put("ratedAt", Instant.now().toString());
        out.add(id, "pathayam.trip.rated", "trip.rated", UUID.randomUUID(), ratingPayload);
    }

    Map<String, Object> lock(UUID id) {
        var r = db.queryForList("select * from trips where id=? for update", id);
        if (r.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "Trip not found");
        return r.get(0);
    }

    void checkDriver(Map<String, Object> t, UUID c) {
        if (!c.equals(t.get("driver_id")))
            throw new ApiException(HttpStatus.NOT_FOUND, "Trip not found");
    }

    void transition(UUID id, String target, UUID actor, String role, String reason, BigDecimal fee) {
        var t = lock(id);
        TripStatus from = TripStatus.valueOf((String) t.get("status"));
        TripStatus to = TripStatus.valueOf(target);
        if (!sm.legal(from, to))
            throw new ApiException(HttpStatus.CONFLICT, "Cannot transition from " + from + " to " + to);
        db.update(
                "update trips set status=?,cancellation_fee=?,"
                        + "ended_at=case when ? like 'CANCELLED_%' then now() else ended_at end,"
                        + "version=version+1 where id=?",
                target, fee, target, id);
        db.update(
                "insert into trip_status_history(trip_id,from_status,to_status,actor_id,actor_role,reason)"
                        + " values(?,?,?,?,?,?)",
                id, from.name(), target, actor, role, reason);
        var ev = new LinkedHashMap<String, Object>();
        ev.put("tripId", id);
        ev.put("rideRequestId", t.get("ride_request_id"));
        ev.put("riderId", t.get("rider_id"));
        ev.put("driverId", t.get("driver_id"));
        ev.put("status", target);
        ev.put("previousStatus", from.name());
        ev.put("distanceKm", t.get("distance_km"));
        ev.put("durationSeconds", t.get("duration_seconds"));
        ev.put("fare", t.get("fare"));
        ev.put("cancellationFee", fee);
        out.add(id, "pathayam.trip.status.changed", "trip.status.changed", UUID.randomUUID(), ev);
    }

    @Transactional
    public void payment(JsonNode x) {
        UUID id = UUID.fromString(x.get("tripId").asText());
        var rs = db.queryForList("select * from trips where id=? for update", id);
        if (rs.isEmpty()) return;
        var t = rs.get(0);
        String st = x.get("status").asText();
        if (st.equals("SUCCEEDED") && Set.of("COMPLETED", "PAYMENT_FAILED").contains(t.get("status"))) {
            db.update(
                    "update trips set status='PAID',fare=?,payment_id=?,version=version+1 where id=?",
                    x.get("amount").decimalValue(),
                    UUID.fromString(x.get("paymentId").asText()),
                    id);
            db.update(
                    "insert into trip_status_history(trip_id,from_status,to_status,actor_id,actor_role,reason)"
                            + " values(?,?,?,?,?,?)",
                    id, t.get("status"), "PAID", null, "SYSTEM", "Payment succeeded");
        } else if (st.equals("FAILED") && "COMPLETED".equals(t.get("status"))) {
            db.update(
                    "update trips set status='PAYMENT_FAILED',fare=?,payment_id=?,version=version+1 where id=?",
                    x.get("amount").decimalValue(),
                    UUID.fromString(x.get("paymentId").asText()),
                    id);
            db.update(
                    "insert into trip_status_history(trip_id,from_status,to_status,actor_id,actor_role,reason)"
                            + " values(?,?,?,?,?,?)",
                    id, "COMPLETED", "PAYMENT_FAILED", null, "SYSTEM", "Payment failed");
        } else if (st.equals("REFUNDED")) {
            // Record payment_id but do NOT change trip status — a refund is a money event, not a trip event
            db.update("update trips set payment_id=? where id=?",
                    UUID.fromString(x.get("paymentId").asText()), id);
            log.warn("payment.settled REFUNDED for trip {}, payment_id recorded, status unchanged ({})",
                    id, t.get("status"));
        } else {
            log.warn("Ignoring payment.settled with status={} for trip {} in state {}",
                    st, id, t.get("status"));
        }
    }
}
