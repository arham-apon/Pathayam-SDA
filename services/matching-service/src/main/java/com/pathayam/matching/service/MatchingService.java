package com.pathayam.matching.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.pathayam.matching.domain.Geo;
import com.pathayam.matching.infra.Json;
import com.pathayam.matching.infra.OutboxService;
import com.pathayam.matching.infra.ProcessedEvents;
import com.pathayam.matching.web.Errors.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MatchingService {

    final JdbcTemplate db;
    final Json json;
    final ProcessedEvents pe;
    final OutboxService outbox;

    @Value("${pathayam.matching.max-attempts:3}")
    int maxAttempts;

    @Value("${pathayam.matching.offer-timeout-seconds:15}")
    int offerTimeoutSeconds;

    @Value("${pathayam.matching.retry-backoff-seconds:5}")
    int retryBackoffSeconds;

    @Value("${pathayam.matching.search-radius-km:3}")
    double searchRadiusKm;

    @Value("${pathayam.matching.weight-distance:0.60}")
    double weightDistance;

    @Value("${pathayam.matching.weight-rating:0.25}")
    double weightRating;

    @Value("${pathayam.matching.weight-acceptance:0.15}")
    double weightAcceptance;

    public MatchingService(JdbcTemplate db, Json json, ProcessedEvents pe, OutboxService outbox) {
        this.db = db;
        this.json = json;
        this.pe = pe;
        this.outbox = outbox;
    }

    @Transactional
    public void event(String raw) {
        JsonNode e = json.read(raw, JsonNode.class);
        if (!pe.first(UUID.fromString(e.get("eventId").asText()))) return;
        JsonNode x = e.get("payload");
        String type = e.get("eventType").asText();
        switch (type) {
            case "driver.availability.changed" -> availability(x);
            case "driver.location.updated"     -> location(x);
            case "ride.requested"              -> request(x);
            case "ride.cancelled"              -> cancel(x);
        }
    }

    void availability(JsonNode x) {
        UUID id = UUID.fromString(x.get("driverId").asText());
        String status = x.get("status").asText();
        Instant changedAt = Instant.parse(x.get("changedAt").asText());
        db.update(
                "insert into driver_projection(driver_id,status,vehicle_type,rating,acceptance_rate,availability_at,updated_at)"
                        + " values(?,?,?,?,?,?,now()) on conflict(driver_id) do update"
                        + " set status=excluded.status,vehicle_type=excluded.vehicle_type,"
                        + "     rating=excluded.rating,acceptance_rate=excluded.acceptance_rate,"
                        + "     availability_at=excluded.availability_at,updated_at=now()"
                        + " where (driver_projection.availability_at is null"
                        + "    or driver_projection.availability_at<=excluded.availability_at)"
                        + "   and (driver_projection.status!='RESERVED'"
                        + "    or driver_projection.reserved_until is null"
                        + "    or excluded.availability_at>driver_projection.reserved_until)",
                id, status,
                x.path("vehicleType").asText(null),
                x.path("rating").isNull() || x.path("rating").isMissingNode() ? 4.5 : x.path("rating").asDouble(),
                x.path("acceptanceRate").isNull() || x.path("acceptanceRate").isMissingNode() ? 1.0 : x.path("acceptanceRate").asDouble(),
                changedAt);
    }

    void location(JsonNode x) {
        UUID id = UUID.fromString(x.get("driverId").asText());
        Instant at = Instant.parse(x.get("recordedAt").asText());
        db.update(
                "insert into driver_projection(driver_id,status,latitude,longitude,location_at)"
                        + " values(?,'OFFLINE',?,?,?) on conflict(driver_id) do update"
                        + " set latitude=excluded.latitude,longitude=excluded.longitude,"
                        + "     location_at=excluded.location_at,updated_at=now()"
                        + " where driver_projection.location_at is null"
                        + "    or driver_projection.location_at<=excluded.location_at",
                id,
                x.get("latitude").asDouble(),
                x.get("longitude").asDouble(),
                at);
    }

    void request(JsonNode x) {
        UUID id = UUID.fromString(x.get("rideRequestId").asText());
        db.update(
                "insert into match_requests(id,rider_id,status,pickup_latitude,pickup_longitude,"
                        + "dropoff_latitude,dropoff_longitude,pickup_address,dropoff_address,"
                        + "estimated_distance_km,estimated_fare,next_attempt_at)"
                        + " values(?,?,?,?,?,?,?,?,?,?,?,now()) on conflict do nothing",
                id,
                UUID.fromString(x.get("riderId").asText()),
                "SEARCHING",
                x.get("pickupLatitude").asDouble(),
                x.get("pickupLongitude").asDouble(),
                x.get("dropoffLatitude").asDouble(),
                x.get("dropoffLongitude").asDouble(),
                x.path("pickupAddress").asText(null),
                x.path("dropoffAddress").asText(null),
                x.get("estimatedDistanceKm").decimalValue(),
                x.get("estimatedFare").decimalValue());
    }

    @Transactional
    void cancel(JsonNode x) {
        UUID id = UUID.fromString(x.get("rideRequestId").asText());
        List<Map<String, Object>> rs = db.queryForList(
                "select id,driver_id from match_offers where match_request_id=? and status='OFFERED'", id);
        db.update("update match_requests set status='ABANDONED',resolved_at=now() where id=? and status='SEARCHING'", id);
        db.update("update match_offers set status='EXPIRED',responded_at=now() where match_request_id=? and status='OFFERED'", id);
        for (var r : rs) {
            db.update(
                    "update driver_projection set status='AVAILABLE',reserved_until=null,version=version+1"
                            + " where driver_id=? and status='RESERVED'",
                    r.get("driver_id"));
        }
    }

    @Transactional
    public void dispatch() {
        List<Map<String, Object>> req = db.queryForList(
                "select * from match_requests where status='SEARCHING' and next_attempt_at<=now()"
                        + " order by created_at limit 20 for update skip locked");
        for (var r : req) {
            UUID id = (UUID) r.get("id");
            int attempts = ((Number) r.get("attempts")).intValue();
            if (attempts >= maxAttempts) {
                db.update("update match_requests set status='NO_DRIVER_FOUND',resolved_at=now() where id=?", id);
                outbox.add(id, "pathayam.ride.no_driver_found", "ride.no_driver_found",
                        UUID.randomUUID(),
                        Map.of("rideRequestId", id,
                                "riderId", r.get("rider_id"),
                                "attempts", maxAttempts,
                                "decidedAt", Instant.now().toString()));
                logHistory(id, null, "NO_CANDIDATES", "Max attempts exhausted");
                continue;
            }
            double lat = ((Number) r.get("pickup_latitude")).doubleValue();
            double lon = ((Number) r.get("pickup_longitude")).doubleValue();
            double radius = attempts == 0 ? searchRadiusKm : attempts == 1 ? searchRadiusKm + 2 : searchRadiusKm + 5;
            double ld = radius / 111.32;
            double od = Math.abs(lat) > 89 ? 180 : radius / (111.32 * Math.cos(Math.toRadians(lat)));
            var cs = db.queryForList(
                    "select * from driver_projection where status='AVAILABLE'"
                            + " and location_at>now()-interval '60 seconds'"
                            + " and latitude between ? and ? and longitude between ? and ?"
                            + " and driver_id not in(select driver_id from match_offers where match_request_id=?)"
                            + " limit 200",
                    lat - ld, lat + ld, lon - od, lon + od, id);
            // Filter by exact haversine distance <= radiusKm
            List<Map<String, Object>> filtered = new ArrayList<>();
            for (var c : cs) {
                double d = Geo.distanceKm(lat, lon,
                        ((Number) c.get("latitude")).doubleValue(),
                        ((Number) c.get("longitude")).doubleValue());
                if (d <= radius) {
                    filtered.add(c);
                }
            }
            final double r2 = radius;
            filtered.sort((a, b) -> {
                double da = Geo.distanceKm(lat, lon,
                        ((Number) a.get("latitude")).doubleValue(),
                        ((Number) a.get("longitude")).doubleValue());
                double dbb = Geo.distanceKm(lat, lon,
                        ((Number) b.get("latitude")).doubleValue(),
                        ((Number) b.get("longitude")).doubleValue());
                double sa = score(da, r2, a);
                double sb = score(dbb, r2, b);
                int c = Double.compare(sb, sa);
                if (c != 0) return c;
                c = Double.compare(da, dbb);
                return c != 0 ? c : a.get("driver_id").toString().compareTo(b.get("driver_id").toString());
            });
            boolean made = false;
            for (var c : filtered) {
                UUID did = (UUID) c.get("driver_id");
                long ver = ((Number) c.get("version")).longValue();
                int n = db.update(
                        "update driver_projection set status='RESERVED',reserved_until=now()+interval '"
                                + offerTimeoutSeconds + " seconds',"
                                + "version=version+1,updated_at=now()"
                                + " where driver_id=? and status='AVAILABLE' and version=?",
                        did, ver);
                if (n == 1) {
                    double dist = Geo.distanceKm(lat, lon,
                            ((Number) c.get("latitude")).doubleValue(),
                            ((Number) c.get("longitude")).doubleValue());
                    double sc = score(dist, r2, c);
                    db.update(
                            "insert into match_offers(id,match_request_id,driver_id,attempt_number,score,distance_km,expires_at)"
                                    + " values(?,?,?,?,?,?,now()+interval '" + offerTimeoutSeconds + " seconds')",
                            UUID.randomUUID(), id, did, attempts + 1,
                            sc, BigDecimal.valueOf(dist).setScale(3, RoundingMode.HALF_UP));
                    db.update(
                            "update match_requests set attempts=attempts+1,next_attempt_at=now()+interval '"
                                    + offerTimeoutSeconds + " seconds'"
                                    + " where id=?",
                            id);
                    logHistory(id, did, "OFFERED", "score=" + String.format("%.4f", sc));
                    made = true;
                    break;
                }
            }
            if (!made) {
                db.update(
                        "update match_requests set attempts=attempts+1,next_attempt_at=now()+interval '"
                                + retryBackoffSeconds + " seconds'"
                                + " where id=?",
                        id);
                logHistory(id, null, "NO_CANDIDATES", "No available drivers within " + radius + " km");
            }
        }
    }

    double score(double d, double r, Map<String, Object> x) {
        double rating = x.get("rating") == null ? 4.5 : ((Number) x.get("rating")).doubleValue();
        double acc = x.get("acceptance_rate") == null ? 1 : ((Number) x.get("acceptance_rate")).doubleValue();
        return weightDistance * (1 - Math.min(d, r) / r) + weightRating * ((rating - 1) / 4) + weightAcceptance * acc;
    }

    @Transactional
    public Map<String, Object> accept(UUID offerId, UUID caller) {
        var os = db.queryForList("select * from match_offers where id=? for update", offerId);
        if (os.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "Offer not found");
        var o = os.get(0);
        if (!caller.equals(o.get("driver_id"))) throw new ApiException(HttpStatus.NOT_FOUND, "Offer not found");
        if (!"OFFERED".equals(o.get("status")))
            throw new ApiException(HttpStatus.CONFLICT, "Offer already " + o.get("status"));
        if (((java.sql.Timestamp) o.get("expires_at")).toInstant().isBefore(Instant.now())) {
            db.update("update match_offers set status='EXPIRED',responded_at=now() where id=?", offerId);
            db.update(
                    "update driver_projection set status='AVAILABLE',reserved_until=null,version=version+1"
                            + " where driver_id=? and status='RESERVED'",
                    caller);
            logHistory((UUID) o.get("match_request_id"), caller, "EXPIRED", "Accepted after expiry");
            throw new ApiException(HttpStatus.CONFLICT, "Offer expired");
        }
        UUID mr = (UUID) o.get("match_request_id");
        var rs = db.queryForList("select * from match_requests where id=? for update", mr);
        if (rs.isEmpty() || !"SEARCHING".equals(rs.get(0).get("status"))) {
            // Cancelled-in-flight: expire the offer and release the driver
            db.update("update match_offers set status='EXPIRED',responded_at=now() where id=?", offerId);
            db.update(
                    "update driver_projection set status='AVAILABLE',reserved_until=null,version=version+1"
                            + " where driver_id=? and status='RESERVED'",
                    caller);
            logHistory(mr, caller, "EXPIRED", "Request no longer searching");
            throw new ApiException(HttpStatus.CONFLICT, "Ride is no longer searching");
        }
        UUID trip = UUID.randomUUID();
        db.update("update match_offers set status='ACCEPTED',responded_at=now() where id=?", offerId);
        db.update("update match_requests set status='MATCHED',matched_driver_id=?,trip_id=?,resolved_at=now() where id=?",
                caller, trip, mr);
        db.update("update driver_projection set status='BUSY',reserved_until=null,version=version+1 where driver_id=?",
                caller);
        var x = rs.get(0);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("rideRequestId", mr);
        payload.put("riderId", x.get("rider_id"));
        payload.put("driverId", caller);
        payload.put("tripId", trip);
        payload.put("vehicleType",
                db.queryForObject("select vehicle_type from driver_projection where driver_id=?", String.class, caller));
        payload.put("matchedAt", Instant.now().toString());
        payload.put("pickupLatitude", x.get("pickup_latitude"));
        payload.put("pickupLongitude", x.get("pickup_longitude"));
        payload.put("dropoffLatitude", x.get("dropoff_latitude"));
        payload.put("dropoffLongitude", x.get("dropoff_longitude"));
        payload.put("estimatedDistanceKm", x.get("estimated_distance_km"));
        payload.put("estimatedFare", x.get("estimated_fare").toString());
        outbox.add(mr, "pathayam.ride.matched", "ride.matched", UUID.randomUUID(), payload);
        logHistory(mr, caller, "ACCEPTED", "tripId=" + trip);
        logHistory(mr, caller, "RESOLVED", "Matched to driver " + caller);
        return Map.of("tripId", trip, "rideRequestId", mr, "acceptedAt", Instant.now().toString());
    }

    @Transactional
    public void reject(UUID id, UUID caller) {
        var rs = db.queryForList("select * from match_offers where id=? for update", id);
        if (rs.isEmpty() || !caller.equals(rs.get(0).get("driver_id")))
            throw new ApiException(HttpStatus.NOT_FOUND, "Offer not found");
        if (!"OFFERED".equals(rs.get(0).get("status")))
            throw new ApiException(HttpStatus.CONFLICT, "Offer already " + rs.get(0).get("status"));
        UUID mr = (UUID) rs.get(0).get("match_request_id");
        db.update("update match_offers set status='REJECTED',responded_at=now() where id=?", id);
        db.update(
                "update driver_projection set status='AVAILABLE',reserved_until=null,version=version+1 where driver_id=?",
                caller);
        db.update("update match_requests set next_attempt_at=now() where id=? and status='SEARCHING'", mr);
        logHistory(mr, caller, "REJECTED", null);
    }

    void logHistory(UUID matchRequestId, UUID driverId, String event, String detail) {
        db.update(
                "insert into match_history(match_request_id,driver_id,event,detail) values(?,?,?,?)",
                matchRequestId, driverId, event, detail);
    }
}
