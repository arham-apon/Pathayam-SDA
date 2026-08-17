package com.pathayam.payment.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class FareCalculator {

    private static final Logger log = LoggerFactory.getLogger(FareCalculator.class);

    final JdbcTemplate db;

    public FareCalculator(JdbcTemplate d) {
        db = d;
    }

    public Money calculate(String vehicle, BigDecimal km, int sec, BigDecimal surge) {
        var rows = db.queryForList(
                "select * from fare_rules where vehicle_type=? order by effective_from desc limit 1",
                vehicle);
        Map<String, Object> r;
        if (rows.isEmpty()) {
            log.warn("Unknown vehicleType '{}', falling back to CAR fare rules", vehicle);
            r = db.queryForMap("select * from fare_rules where vehicle_type='CAR' limit 1");
        } else {
            r = rows.get(0);
        }
        long min = (sec + 59) / 60;
        BigDecimal sub = ((BigDecimal) r.get("base_fare"))
                .add(((BigDecimal) r.get("per_km")).multiply(km))
                .add(((BigDecimal) r.get("per_minute")).multiply(BigDecimal.valueOf(min)));
        BigDecimal s = surge.max(BigDecimal.ONE).min(new BigDecimal("3.00"));
        BigDecimal total = sub.multiply(s).setScale(2, RoundingMode.HALF_UP);
        return Money.bdt(total.max(((BigDecimal) r.get("minimum_fare")).setScale(2, RoundingMode.HALF_UP)));
    }
}