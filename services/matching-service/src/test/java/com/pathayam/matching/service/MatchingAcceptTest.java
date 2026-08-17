package com.pathayam.matching.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.matching.infra.Json;
import com.pathayam.matching.infra.OutboxService;
import com.pathayam.matching.infra.ProcessedEvents;
import com.pathayam.matching.web.Errors.ApiException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Offer acceptance is the saga that hands one rider to one driver. Two drivers must
 * never end up on the same request, and a driver must never be left RESERVED after a
 * refusal — a stranded reservation takes that driver out of matching until it expires.
 */
class MatchingAcceptTest {

    private static final UUID OFFER = UUID.fromString("cccccccc-0000-4000-8000-000000000001");
    private static final UUID REQUEST = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001");
    private static final UUID DRIVER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID RIDER = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private JdbcTemplate db;
    private OutboxService outbox;
    private MatchingService service;
    private final List<String> statements = new ArrayList<>();
    private final List<Object[]> parameters = new ArrayList<>();

    @BeforeEach
    void setUp() {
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
        outbox = mock(OutboxService.class);
        service = new MatchingService(db, new Json(new ObjectMapper().findAndRegisterModules()),
                mock(ProcessedEvents.class), outbox);
        when(db.queryForObject(anyString(), eq(String.class), any())).thenReturn("CAR");
        stubOffer("OFFERED", Instant.now().plusSeconds(15));
        stubRequest("SEARCHING");
    }

    private void stubOffer(String status, Instant expiresAt) {
        Map<String, Object> o = new HashMap<>();
        o.put("id", OFFER);
        o.put("match_request_id", REQUEST);
        o.put("driver_id", DRIVER);
        o.put("status", status);
        o.put("expires_at", Timestamp.from(expiresAt));
        when(db.queryForList(eq("select * from match_offers where id=? for update"), eq(OFFER)))
                .thenReturn(List.of(o));
    }

    private void stubRequest(String status) {
        Map<String, Object> r = new HashMap<>();
        r.put("id", REQUEST);
        r.put("rider_id", RIDER);
        r.put("status", status);
        r.put("pickup_latitude", new BigDecimal("23.7925"));
        r.put("pickup_longitude", new BigDecimal("90.4078"));
        r.put("dropoff_latitude", new BigDecimal("23.7509"));
        r.put("dropoff_longitude", new BigDecimal("90.3934"));
        r.put("estimated_distance_km", new BigDecimal("6.4"));
        r.put("estimated_fare", new BigDecimal("234.80"));
        when(db.queryForList(eq("select * from match_requests where id=? for update"), eq(REQUEST)))
                .thenReturn(status == null ? List.of() : List.of(r));
    }

    private boolean ran(String fragment) {
        return statements.stream().anyMatch(s -> s.contains(fragment));
    }

    // ------------------------------------------------------------------ happy path

    @Test
    @DisplayName("accepting an offer matches the request, busies the driver and publishes ride.matched")
    void acceptCompletesTheSaga() {
        Map<String, Object> result = service.accept(OFFER, DRIVER);

        assertThat(result).containsKeys("tripId", "rideRequestId", "acceptedAt");
        assertThat(ran("set status='ACCEPTED'")).isTrue();
        assertThat(ran("set status='MATCHED'")).isTrue();
        assertThat(ran("set status='BUSY'")).isTrue();
        verify(outbox).add(eq(REQUEST), eq("pathayam.ride.matched"), eq("ride.matched"), any(), any());
    }

    @Test
    @DisplayName("the trip id in the event is the same one returned to the driver")
    void tripIdIsConsistent() {
        Map<String, Object> result = service.accept(OFFER, DRIVER);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<Map<String, Object>> payload =
                org.mockito.ArgumentCaptor.forClass((Class<Map<String, Object>>) (Class<?>) Map.class);
        verify(outbox).add(any(), anyString(), anyString(), any(), payload.capture());
        assertThat(payload.getValue().get("tripId")).isEqualTo(result.get("tripId"));
        assertThat(payload.getValue().get("riderId")).isEqualTo(RIDER);
        assertThat(payload.getValue().get("driverId")).isEqualTo(DRIVER);
    }

    @Test
    @DisplayName("the driver's reservation is cleared when the offer is accepted")
    void reservationIsClearedOnAccept() {
        service.accept(OFFER, DRIVER);
        assertThat(ran("reserved_until=null")).isTrue();
    }

    // ------------------------------------------------------------------ refusals

    @Test
    @DisplayName("an offer belonging to another driver is a 404, not a 403")
    void anotherDriversOfferIsNotFound() {
        assertThatThrownBy(() -> service.accept(OFFER, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not found");
        verify(outbox, never()).add(any(), anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("an offer that does not exist is a 404")
    void unknownOffer() {
        when(db.queryForList(anyString(), eq(OFFER))).thenReturn(List.of());
        assertThatThrownBy(() -> service.accept(OFFER, DRIVER)).isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("an offer already accepted cannot be accepted twice")
    void doubleAcceptIsRefused() {
        stubOffer("ACCEPTED", Instant.now().plusSeconds(15));
        assertThatThrownBy(() -> service.accept(OFFER, DRIVER))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("already");
        verify(outbox, never()).add(any(), anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("accepting after the countdown releases the driver instead of stranding them")
    void expiredOfferReleasesTheDriver() {
        stubOffer("OFFERED", Instant.now().minusSeconds(1));

        assertThatThrownBy(() -> service.accept(OFFER, DRIVER))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("expired");

        assertThat(ran("set status='EXPIRED'")).isTrue();
        assertThat(ran("set status='AVAILABLE'"))
                .as("a driver left RESERVED is out of matching until the reservation lapses")
                .isTrue();
        verify(outbox, never()).add(any(), anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("accepting a ride the rider already cancelled releases the driver")
    void cancelledInFlightReleasesTheDriver() {
        stubRequest(null);  // the request row is gone

        assertThatThrownBy(() -> service.accept(OFFER, DRIVER))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("no longer searching");

        assertThat(ran("set status='AVAILABLE'")).isTrue();
        verify(outbox, never()).add(any(), anyString(), anyString(), any(), any());
    }

    @Test
    @DisplayName("a request already matched to somebody else does not match a second driver")
    void alreadyMatchedRequestIsRefused() {
        stubRequest("MATCHED");

        assertThatThrownBy(() -> service.accept(OFFER, DRIVER)).isInstanceOf(ApiException.class);
        assertThat(ran("set status='MATCHED',matched_driver_id=")).isFalse();
        verify(outbox, never()).add(any(), anyString(), anyString(), any(), any());
    }

    // ------------------------------------------------------------------ reject

    @Test
    @DisplayName("rejecting frees the driver and puts the request back in the queue immediately")
    void rejectFreesTheDriverAndRetriesAtOnce() {
        service.reject(OFFER, DRIVER);

        assertThat(ran("set status='REJECTED'")).isTrue();
        assertThat(ran("set status='AVAILABLE'")).isTrue();
        assertThat(ran("set next_attempt_at=now()"))
                .as("without this the rider waits out the backoff for a driver who already said no")
                .isTrue();
    }

    @Test
    @DisplayName("another driver's offer cannot be rejected")
    void rejectChecksOwnership() {
        assertThatThrownBy(() -> service.reject(OFFER, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not found");
        assertThat(ran("set status='REJECTED'")).isFalse();
    }

    @Test
    @DisplayName("an offer already answered cannot be rejected again")
    void doubleRejectIsRefused() {
        stubOffer("REJECTED", Instant.now().plusSeconds(15));
        assertThatThrownBy(() -> service.reject(OFFER, DRIVER))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("already");
    }

    @Test
    @DisplayName("every refusal path logs to match_history, so a missed match can be explained")
    void refusalsAreAudited() {
        stubOffer("OFFERED", Instant.now().minusSeconds(1));
        assertThatThrownBy(() -> service.accept(OFFER, DRIVER)).isInstanceOf(ApiException.class);
        assertThat(ran("insert into match_history")).isTrue();
    }
}
