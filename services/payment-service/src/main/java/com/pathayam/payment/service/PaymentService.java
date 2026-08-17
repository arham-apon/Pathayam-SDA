package com.pathayam.payment.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.pathayam.payment.domain.FareCalculator;
import com.pathayam.payment.domain.Money;
import com.pathayam.payment.domain.PaymentProvider;
import com.pathayam.payment.infra.Json;
import com.pathayam.payment.infra.OutboxService;
import com.pathayam.payment.infra.ProcessedEvents;
import com.pathayam.payment.web.Errors.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    final JdbcTemplate db;
    final Json json;
    final ProcessedEvents pe;
    final OutboxService out;
    final FareCalculator fare;
    final PaymentProvider provider;

    @Value("${pathayam.payment.surge-multiplier:1.0}")
    BigDecimal surgeMultiplier;

    public PaymentService(JdbcTemplate d, Json j, ProcessedEvents p,
            OutboxService o, FareCalculator f, PaymentProvider pp) {
        db = d;
        json = j;
        pe = p;
        out = o;
        fare = f;
        provider = pp;
    }

    @Transactional
    public void event(String raw) {
        JsonNode e = json.read(raw, JsonNode.class);
        if (!pe.first(UUID.fromString(e.get("eventId").asText()))) return;
        JsonNode x = e.get("payload");
        String st = x.get("status").asText();
        if (st.equals("COMPLETED")) {
            charge(x, "TRIP_FARE", null);
        } else if (st.startsWith("CANCELLED_") && x.hasNonNull("cancellationFee")) {
            charge(x, "CANCELLATION_FEE", x.get("cancellationFee").decimalValue());
        }
    }

    void charge(JsonNode x, String kind, BigDecimal explicit) {
        UUID trip = UUID.fromString(x.get("tripId").asText());
        String sql =
                "insert into payments(id,trip_id,rider_id,driver_id,kind,amount,status,distance_km,duration_seconds,surge_multiplier)"
                        + " values(?,?,?,?,?,?,?,?,?,?) on conflict(trip_id,kind) do nothing";
        UUID pid = UUID.randomUUID();
        BigDecimal surge = surgeMultiplier.max(BigDecimal.ONE).min(new BigDecimal("3.00"));
        BigDecimal amount = explicit != null
                ? explicit.setScale(2, RoundingMode.HALF_UP)
                : fare.calculate(
                        x.path("vehicleType").asText("CAR"),
                        x.path("distanceKm").decimalValue(),
                        x.path("durationSeconds").asInt(),
                        surge).amount();
        int n = db.update(sql,
                pid, trip,
                UUID.fromString(x.get("riderId").asText()),
                UUID.fromString(x.get("driverId").asText()),
                kind, amount, "PENDING",
                x.hasNonNull("distanceKm") ? x.get("distanceKm").decimalValue() : null,
                x.hasNonNull("durationSeconds") ? x.get("durationSeconds").asInt() : null,
                surge);
        if (n == 0) return;
        db.update("update payments set attempts=attempts+1 where id=?", pid);
        var result = provider.charge(pid, Money.bdt(amount));
        int attempt = 1;
        db.update(
                "insert into payment_attempts(payment_id,attempt_no,outcome,provider_ref,detail) values(?,?,?,?,?)",
                pid, attempt,
                result.success() ? "SUCCEEDED" : "FAILED",
                result.providerRef(), result.reason());
        if (result.success()) {
            db.update("update payments set status='SUCCEEDED',settled_at=now() where id=?", pid);
            ledgerCharge(pid, trip,
                    UUID.fromString(x.get("riderId").asText()),
                    UUID.fromString(x.get("driverId").asText()),
                    amount);
            settled(pid, x, amount, "SUCCEEDED");
        } else {
            db.update("update payments set status='FAILED',failure_reason=?,settled_at=now() where id=?",
                    result.reason(), pid);
            settled(pid, x, amount, "FAILED");
        }
    }

    void ledgerCharge(UUID pid, UUID trip, UUID rider, UUID driver, BigDecimal amount) {
        BigDecimal credit = amount.multiply(new BigDecimal("0.80")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = amount.subtract(credit);
        db.update(
                "insert into ledger_entries(payment_id,trip_id,entry_type,account,amount) values(?,?,?,?,?)",
                pid, trip, "CHARGE", "rider:" + rider, amount.negate());
        db.update(
                "insert into ledger_entries(payment_id,trip_id,entry_type,account,amount) values(?,?,?,?,?)",
                pid, trip, "DRIVER_CREDIT", "driver:" + driver, credit);
        db.update(
                "insert into ledger_entries(payment_id,trip_id,entry_type,account,amount) values(?,?,?,?,?)",
                pid, trip, "PLATFORM_FEE", "platform", fee);
    }

    void settled(UUID pid, JsonNode x, BigDecimal amount, String status) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("paymentId", pid);
        p.put("tripId", UUID.fromString(x.get("tripId").asText()));
        p.put("riderId", UUID.fromString(x.get("riderId").asText()));
        p.put("driverId", UUID.fromString(x.get("driverId").asText()));
        p.put("amount", amount.setScale(2, RoundingMode.HALF_UP).toString());
        p.put("currency", "BDT");
        p.put("status", status);
        p.put("method", "MOCK_CARD");
        p.put("settledAt", Instant.now().toString());
        out.add(pid, "pathayam.payment.settled", "payment.settled", UUID.randomUUID(), p);
    }

    public Map<String, Object> quote(String vehicle, BigDecimal km, int sec) {
        BigDecimal surge = surgeMultiplier.max(BigDecimal.ONE).min(new BigDecimal("3.00"));
        Money m = fare.calculate(vehicle, km, sec, surge);
        // Load fare rules from DB for accurate breakdown
        var rows = db.queryForList(
                "select * from fare_rules where vehicle_type=? order by effective_from desc limit 1",
                vehicle);
        Map<String, Object> r = rows.isEmpty()
                ? db.queryForMap("select * from fare_rules where vehicle_type='CAR' limit 1")
                : rows.get(0);
        long minutes = (sec + 59) / 60;
        BigDecimal baseFare = (BigDecimal) r.get("base_fare");
        BigDecimal perKm = (BigDecimal) r.get("per_km");
        BigDecimal perMinute = (BigDecimal) r.get("per_minute");
        BigDecimal minimumFare = (BigDecimal) r.get("minimum_fare");
        BigDecimal distanceCost = perKm.multiply(km).setScale(2, RoundingMode.HALF_UP);
        BigDecimal timeCost = perMinute.multiply(BigDecimal.valueOf(minutes)).setScale(2, RoundingMode.HALF_UP);
        return Map.of(
                "amount", m.amount().toString(),
                "currency", "BDT",
                "breakdown", Map.of(
                        "base", baseFare.setScale(2, RoundingMode.HALF_UP).toString(),
                        "distance", distanceCost.toString(),
                        "time", timeCost.toString(),
                        "surge", surge.doubleValue(),
                        "minimumApplied", m.amount().compareTo(minimumFare.setScale(2, RoundingMode.HALF_UP)) == 0));
    }

    @Transactional
    public Map<String, Object> retry(UUID id) {
        var p = lock(id);
        if (!"FAILED".equals(p.get("status")) || ((Number) p.get("attempts")).intValue() >= 3)
            throw new ApiException(HttpStatus.CONFLICT, "Payment cannot be retried");
        db.update("update payments set attempts=attempts+1 where id=?", id);
        var res = provider.charge(id, Money.bdt((BigDecimal) p.get("amount")));
        int no = ((Number) p.get("attempts")).intValue() + 1;
        db.update(
                "insert into payment_attempts(payment_id,attempt_no,outcome,provider_ref,detail) values(?,?,?,?,?)",
                id, no,
                res.success() ? "SUCCEEDED" : "FAILED",
                res.providerRef(), res.reason());
        if (res.success()) {
            db.update("update payments set status='SUCCEEDED',settled_at=now() where id=?", id);
            // The ledger has to be written here too. charge() writes it on a first-attempt
            // success; without the same call a payment that succeeds on retry is SUCCEEDED
            // in the payments table with no entries behind it — the rider is charged, the
            // driver is never credited, and the books do not balance.
            ledgerCharge(id, (UUID) p.get("trip_id"), (UUID) p.get("rider_id"),
                    (UUID) p.get("driver_id"), (BigDecimal) p.get("amount"));
            var x = Map.of("tripId", p.get("trip_id"), "riderId", p.get("rider_id"), "driverId", p.get("driver_id"));
            settled(id, json.read(json.write(x), JsonNode.class), (BigDecimal) p.get("amount"), "SUCCEEDED");
        } else {
            db.update("update payments set failure_reason=? where id=?", res.reason(), id);
        }
        return db.queryForMap("select * from payments where id=?", id);
    }

    @Transactional
    public Map<String, Object> refund(UUID id, BigDecimal amount, String reason, UUID admin, String key) {
        if (key == null || key.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "Missing Idempotency-Key");
        var existing = db.queryForList("select response_body,status_code from idempotency_keys where key=?", key);
        if (!existing.isEmpty()) {
            Map<String, Object> stored = json.read(existing.get(0).get("response_body").toString(), Map.class);
            // A key replayed against a *different* payment is a client bug, not a retry.
            // Returning the stored body there would answer with somebody else's refund and
            // look like a success, so it is refused instead.
            Object storedPayment = stored.get("paymentId");
            if (storedPayment != null && !storedPayment.toString().equals(id.toString())) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used for a different payment");
            }
            return stored;
        }
        if (reason == null || reason.length() < 10 || reason.length() > 200)
            throw new ApiException(HttpStatus.BAD_REQUEST, "Reason must be 10..200 chars");
        var p = lock(id);
        if (!"SUCCEEDED".equals(p.get("status")))
            throw new ApiException(HttpStatus.CONFLICT, "Payment is not succeeded");
        BigDecimal refunded = db.queryForObject(
                "select coalesce(sum(amount),0) from refunds where payment_id=? and status='COMPLETED'",
                BigDecimal.class, id);
        BigDecimal remaining = ((BigDecimal) p.get("amount")).subtract(refunded);
        if (amount.compareTo(BigDecimal.ZERO) <= 0 || amount.compareTo(remaining) > 0)
            throw new ApiException(HttpStatus.BAD_REQUEST, "Exceeds refundable amount");
        UUID rid = UUID.randomUUID();
        db.update(
                "insert into refunds(id,payment_id,amount,reason,status,requested_by,completed_at) values(?,?,?,?,?,?,now())",
                rid, id, amount.setScale(2, RoundingMode.HALF_UP), reason, "COMPLETED", admin);
        UUID trip = (UUID) p.get("trip_id");
        BigDecimal credit = amount.multiply(new BigDecimal(".80")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = amount.subtract(credit);
        db.update(
                "insert into ledger_entries(payment_id,trip_id,entry_type,account,amount) values(?,?,?,?,?)",
                id, trip, "REFUND", "rider:" + p.get("rider_id"), amount);
        db.update(
                "insert into ledger_entries(payment_id,trip_id,entry_type,account,amount) values(?,?,?,?,?)",
                id, trip, "REFUND", "driver:" + p.get("driver_id"), credit.negate());
        db.update(
                "insert into ledger_entries(payment_id,trip_id,entry_type,account,amount) values(?,?,?,?,?)",
                id, trip, "REFUND", "platform", fee.negate());
        if (amount.compareTo(remaining) == 0)
            db.update("update payments set status='REFUNDED' where id=?", id);
        // Publish payment.settled REFUNDED event so package B can reverse driver earnings
        Map<String, Object> refundEvent = new LinkedHashMap<>();
        refundEvent.put("paymentId", id);
        refundEvent.put("tripId", trip);
        refundEvent.put("riderId", p.get("rider_id"));
        refundEvent.put("driverId", p.get("driver_id"));
        refundEvent.put("amount", amount.setScale(2, RoundingMode.HALF_UP).toString());
        refundEvent.put("currency", "BDT");
        refundEvent.put("status", "REFUNDED");
        refundEvent.put("method", "MOCK_CARD");
        refundEvent.put("settledAt", Instant.now().toString());
        out.add(id, "pathayam.payment.settled", "payment.settled", UUID.randomUUID(), refundEvent);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("refundId", rid);
        body.put("paymentId", id);
        body.put("amount", amount.setScale(2, RoundingMode.HALF_UP).toString());
        body.put("status", "COMPLETED");
        db.update("insert into idempotency_keys(key,response_body,status_code) values(?,?::jsonb,200)",
                key, json.write(body));
        return body;
    }

    Map<String, Object> lock(UUID id) {
        var r = db.queryForList("select * from payments where id=? for update", id);
        if (r.isEmpty()) throw new ApiException(HttpStatus.NOT_FOUND, "Payment not found");
        return r.get(0);
    }
}
