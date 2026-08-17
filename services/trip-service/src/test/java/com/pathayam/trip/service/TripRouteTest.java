package com.pathayam.trip.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.trip.domain.TripStateMachine;
import com.pathayam.trip.infra.Json;
import com.pathayam.trip.infra.OutboxService;
import com.pathayam.trip.infra.ProcessedEvents;
import com.pathayam.trip.security.Identity;
import com.pathayam.trip.web.Errors.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Route accumulation is what the fare is charged on, so a bad GPS reading is a money
 * problem. What is asserted here is which points get stored, what the running distance
 * becomes, and — the subtle one — which point the *next* measurement is taken from.
 */
class TripRouteTest {

    private static final UUID TRIP = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
    private static final UUID RIDER = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID DRIVER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final Instant T0 = Instant.parse("2026-08-17T10:00:00Z");

    private JdbcTemplate db;
    private Identity identity;
    private TripService service;
    private final List<String> statements = new ArrayList<>();
    private final List<Object[]> parameters = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // A default Answer, not a stubbed matcher: JdbcTemplate.update is varargs and a
        // matcher cast to Object[] does not bind a multi-parameter call.
        db = mock(JdbcTemplate.class, invocation -> {
            if (!invocation.getMethod().getName().equals("update")) {
                return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
            }
            Object[] raw = invocation.getArguments();
            statements.add((String) raw[0]);
            parameters.add(raw[1] instanceof Object[] flat
                    ? flat
                    : java.util.Arrays.copyOfRange(raw, 1, raw.length));
            return 1;
        });
        identity = mock(Identity.class);
        when(identity.id(any())).thenReturn(DRIVER);
        service = new TripService(db, new Json(new ObjectMapper().findAndRegisterModules()),
                mock(ProcessedEvents.class), mock(OutboxService.class), new TripStateMachine(), identity);
        stubTrip("ONGOING", "0.000");
        when(db.queryForList(
                eq("select latitude,longitude,recorded_at from trip_route_points where trip_id=?"
                        + " order by recorded_at desc limit 1"), eq(TRIP)))
                .thenReturn(List.of());
    }

    private void stubTrip(String status, String distanceKm) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", TRIP);
        row.put("rider_id", RIDER);
        row.put("driver_id", DRIVER);
        row.put("status", status);
        row.put("distance_km", new BigDecimal(distanceKm));
        row.put("ride_request_id", UUID.randomUUID());
        when(db.queryForList(eq("select * from trips where id=? for update"), eq(TRIP)))
                .thenReturn(List.of(row));
        when(db.queryForMap(anyString(), eq(TRIP))).thenReturn(row);
    }

    private static Map<String, Object> point(double lat, double lon, long secondsAfterT0) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("latitude", lat);
        p.put("longitude", lon);
        p.put("recordedAt", T0.plusSeconds(secondsAfterT0).toString());
        return p;
    }

    private HttpServletRequest req() {
        return mock(HttpServletRequest.class);
    }

    /** Every route point actually written, as (tripId, lat, lon, recordedAt). */
    private List<Object[]> stored() {
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < statements.size(); i++) {
            if (statements.get(i).startsWith("insert into trip_route_points")) rows.add(parameters.get(i));
        }
        return rows;
    }

    /** The distance the trip was finally updated to. */
    private BigDecimal recordedDistance() {
        for (int i = statements.size() - 1; i >= 0; i--) {
            if (statements.get(i).startsWith("update trips set distance_km=")) {
                return (BigDecimal) parameters.get(i)[0];
            }
        }
        throw new AssertionError("distance was never written");
    }

    @Test
    @DisplayName("a straight run accumulates the distance between consecutive points")
    void accumulatesDistance() {
        // Three points a little under 500 m apart along a line.
        service.route(TRIP, new ArrayList<>(List.of(
                point(23.7800, 90.4000, 0),
                point(23.7845, 90.4000, 60),
                point(23.7890, 90.4000, 120))), req());

        assertThat(stored()).hasSize(3);
        assertThat(recordedDistance()).isBetween(new BigDecimal("0.9"), new BigDecimal("1.1"));
    }

    @Test
    @DisplayName("points arriving out of order are sorted before anything is measured")
    void outOfOrderPointsAreSorted() {
        service.route(TRIP, new ArrayList<>(List.of(
                point(23.7890, 90.4000, 120),
                point(23.7800, 90.4000, 0),
                point(23.7845, 90.4000, 60))), req());

        List<Object[]> rows = stored();
        assertThat(rows).hasSize(3);
        assertThat((Instant) rows.get(0)[3]).isEqualTo(T0);
        assertThat((Instant) rows.get(2)[3]).isEqualTo(T0.plusSeconds(120));
    }

    @Test
    @DisplayName("the first point of a trip adds no distance — there is nothing to measure from")
    void firstPointAddsNothing() {
        service.route(TRIP, new ArrayList<>(List.of(point(23.78, 90.40, 0))), req());

        assertThat(stored()).hasSize(1);
        assertThat(recordedDistance()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("a point at or before the last stored one is discarded as a duplicate")
    void staleAndDuplicatePointsAreDiscarded() {
        when(db.queryForList(anyString(), eq(TRIP)))
                .thenReturn(List.of(Map.of("latitude", 23.78, "longitude", 90.40,
                        "recorded_at", java.sql.Timestamp.from(T0.plusSeconds(100)))));
        stubTrip("ONGOING", "5.000");

        service.route(TRIP, new ArrayList<>(List.of(
                point(23.7801, 90.4001, 50),    // older than the last stored point
                point(23.7802, 90.4002, 100))), req());  // exactly the same instant

        assertThat(stored()).isEmpty();
        assertThat(recordedDistance()).isEqualByComparingTo(new BigDecimal("5.000"));
    }

    @Test
    @DisplayName("a jump faster than 200 km/h adds no distance")
    void implausibleJumpAddsNoDistance() {
        // 23.78 to 24.78 is about 111 km. In 60 seconds that is 6 600 km/h.
        service.route(TRIP, new ArrayList<>(List.of(
                point(23.7800, 90.4000, 0),
                point(24.7800, 90.4000, 60))), req());

        assertThat(recordedDistance())
                .as("a GPS spike must not be billed as 111 km")
                .isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("a rejected spike does not become the anchor for the next point")
    void aRejectedSpikeDoesNotMoveTheTrip() {
        // Real point, a spike 111 km away one minute later (rejected as 6 600 km/h), then
        // a point 55 m from the real one — forty minutes after the spike, so the journey
        // *back* from the spike reads as a plausible 166 km/h. Anchoring on a point that
        // was rejected bills the rider 111 km for a fifty-five metre crawl.
        service.route(TRIP, new ArrayList<>(List.of(
                point(23.7800, 90.4000, 0),
                point(24.7800, 90.4000, 60),        // spike, rejected
                point(23.7805, 90.4000, 60 + 2400))), req());

        assertThat(recordedDistance())
                .as("the last point is 55 m from the last trusted position, not 111 km")
                .isLessThan(new BigDecimal("1.0"));
    }

    @Test
    @DisplayName("a rejected spike is not stored either, so the route drawn on a map is clean")
    void aRejectedSpikeIsNotStored() {
        service.route(TRIP, new ArrayList<>(List.of(
                point(23.7800, 90.4000, 0),
                point(24.7800, 90.4000, 60))), req());

        assertThat(stored()).hasSize(1);
        assertThat((double) stored().get(0)[1]).isEqualTo(23.7800);
    }

    @Test
    @DisplayName("a plausible fast stretch is still counted — 200 km/h is the ceiling, not 60")
    void motorwaySpeedIsAccepted() {
        // About 1.1 km in 60 s is 66 km/h.
        service.route(TRIP, new ArrayList<>(List.of(
                point(23.7800, 90.4000, 0),
                point(23.7900, 90.4000, 60))), req());

        assertThat(recordedDistance()).isBetween(new BigDecimal("1.0"), new BigDecimal("1.2"));
    }

    @Test
    @DisplayName("route points are refused unless the trip is ongoing")
    void onlyOngoingTripsAcceptPoints() {
        stubTrip("DRIVER_ARRIVED", "0.000");
        assertThatThrownBy(() -> service.route(TRIP,
                new ArrayList<>(List.of(point(23.78, 90.40, 0))), req()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("ONGOING");
    }

    @Test
    @DisplayName("a batch of more than a hundred points is refused")
    void batchSizeIsCapped() {
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 101; i++) many.add(point(23.78 + i * 0.0001, 90.40, i));

        assertThatThrownBy(() -> service.route(TRIP, many, req()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("100");
    }

    @Test
    @DisplayName("exactly a hundred points is allowed")
    void exactlyOneHundredIsAllowed() {
        List<Map<String, Object>> many = new ArrayList<>();
        for (int i = 0; i < 100; i++) many.add(point(23.78 + i * 0.0001, 90.40, i * 10));

        service.route(TRIP, many, req());
        assertThat(stored()).hasSize(100);
    }

    @Test
    @DisplayName("a driver who is not on the trip cannot post points to it")
    void onlyTheAssignedDriverMayPost() {
        when(identity.id(any())).thenReturn(UUID.randomUUID());
        assertThatThrownBy(() -> service.route(TRIP,
                new ArrayList<>(List.of(point(23.78, 90.40, 0))), req()))
                .isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("an empty batch is a no-op, not a crash")
    void emptyBatch() {
        service.route(TRIP, new ArrayList<>(), req());
        assertThat(stored()).isEmpty();
        assertThat(recordedDistance()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("distance carries on from what the trip already had, it does not restart")
    void distanceResumesFromTheStoredTotal() {
        stubTrip("ONGOING", "5.000");
        service.route(TRIP, new ArrayList<>(List.of(
                point(23.7800, 90.4000, 0),
                point(23.7845, 90.4000, 60))), req());

        assertThat(recordedDistance()).isGreaterThan(new BigDecimal("5.4"));
    }
}
