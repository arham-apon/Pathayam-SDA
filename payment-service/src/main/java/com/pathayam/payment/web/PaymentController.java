package com.pathayam.payment.web;

import com.pathayam.payment.security.Identity;
import com.pathayam.payment.service.PaymentService;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/payments")
public class PaymentController {

    final PaymentService s;
    final Identity id;
    final JdbcTemplate db;

    public PaymentController(PaymentService s, Identity i, JdbcTemplate d) {
        this.s = s;
        id = i;
        db = d;
    }

    @PostMapping("/quote")
    public Map<String, Object> quote(@RequestBody Map<String, Object> b) {
        return s.quote(
                (String) b.get("vehicleType"),
                new BigDecimal(b.get("distanceKm").toString()),
                ((Number) b.get("durationSeconds")).intValue());
    }

    @GetMapping("/{id}")
    public Map<String, Object> one(@PathVariable UUID id, HttpServletRequest r) {
        var p = db.queryForMap("select * from payments where id=?", id);
        UUID c = this.id.id(r);
        if (!c.equals(p.get("rider_id")) && !this.id.has(r, "ADMIN"))
            throw new Errors.ApiException(HttpStatus.NOT_FOUND, "Payment not found");
        return p;
    }

    @GetMapping("/trip/{tripId}")
    public List<Map<String, Object>> trip(@PathVariable UUID tripId) {
        return db.queryForList("select * from payments where trip_id=?", tripId);
    }

    @GetMapping("/mine")
    public List<Map<String, Object>> mine(HttpServletRequest r) {
        return db.queryForList("select * from payments where rider_id=? order by created_at desc", id.id(r));
    }

    @PostMapping("/{id}/retry")
    public Map<String, Object> retry(@PathVariable UUID id) {
        return s.retry(id);
    }

    @PostMapping("/{id}/refund")
    public Map<String, Object> refund(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody Map<String, String> b,
            HttpServletRequest r) {
        return s.refund(id, new BigDecimal(b.get("amount")), b.get("reason"), this.id.id(r), key);
    }

    @GetMapping("/{id}/ledger")
    public List<Map<String, Object>> ledger(@PathVariable UUID id) {
        return db.queryForList("select * from ledger_entries where payment_id=? order by id", id);
    }
}
