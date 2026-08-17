package com.pathayam.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.payment.domain.FareCalculator;
import com.pathayam.payment.domain.Money;
import com.pathayam.payment.domain.PaymentProvider;
import com.pathayam.payment.domain.PaymentProvider.ProviderResult;
import com.pathayam.payment.infra.Json;
import com.pathayam.payment.infra.OutboxService;
import com.pathayam.payment.infra.ProcessedEvents;
import com.pathayam.payment.web.Errors.ApiException;
import java.math.BigDecimal;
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
 * The charge, retry and refund paths. The database is a mock, so what is under test is
 * the decision-making: which rows get written, in what order, and with what signs.
 *
 * The ledger is the assertion that matters most. Every payment must leave the books
 * balanced — the rider's debit exactly offset by the driver's credit and the platform
 * fee — because an unbalanced ledger is money that exists nowhere and is not detectable
 * from the payments table alone.
 */
class PaymentServiceTest {

    private static final UUID TRIP = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
    private static final UUID RIDER = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID DRIVER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID ADMIN = UUID.fromString("99999999-9999-4999-8999-999999999999");

    private JdbcTemplate db;
    private ProcessedEvents pe;
    private OutboxService out;
    private FareCalculator fare;
    private PaymentProvider provider;
    private PaymentService service;
    private Json json;

    @BeforeEach
    void setUp() {
        // A default Answer rather than a stubbed matcher: JdbcTemplate.update is varargs,
        // and `any()` cast to Object[] only binds a call that passes one array argument,
        // so a five-parameter insert slipped through unrecorded.
        db = mock(JdbcTemplate.class, invocation -> {
            if (!invocation.getMethod().getName().equals("update")) {
                return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
            }
            Object[] raw = invocation.getArguments();
            statements.add((String) raw[0]);
            Object[] params = raw.length > 1 && raw[1] instanceof Object[] flat
                    ? flat
                    : java.util.Arrays.copyOfRange(raw, 1, raw.length);
            parameters.add(params);
            return updateResult;
        });
        pe = mock(ProcessedEvents.class);
        out = mock(OutboxService.class);
        fare = mock(FareCalculator.class);
        provider = mock(PaymentProvider.class);
        json = new Json(new ObjectMapper().findAndRegisterModules());
        service = new PaymentService(db, json, pe, out, fare, provider);
        service.surgeMultiplier = BigDecimal.ONE;

        when(pe.first(any())).thenReturn(true);
        when(fare.calculate(anyString(), any(), org.mockito.ArgumentMatchers.anyInt(), any()))
                .thenReturn(Money.bdt(new BigDecimal("234.80")));
    }

    private final List<String> statements = new ArrayList<>();
    private final List<Object[]> parameters = new ArrayList<>();
    private int updateResult = 1;

    private JsonNode completedTrip() {
        return json.read("""
                {"tripId":"%s","riderId":"%s","driverId":"%s","status":"COMPLETED",
                 "vehicleType":"CAR","distanceKm":6.4,"durationSeconds":1320}
                """.formatted(TRIP, RIDER, DRIVER), JsonNode.class);
    }

    /** Every ledger_entries insert the service made, in order. */
    private List<Object[]> ledgerWrites() {
        List<Object[]> ledger = new ArrayList<>();
        for (int i = 0; i < statements.size(); i++) {
            if (statements.get(i).startsWith("insert into ledger_entries")) {
                ledger.add(parameters.get(i));
            }
        }
        return ledger;
    }

    private static BigDecimal ledgerSum(List<Object[]> writes) {
        BigDecimal total = BigDecimal.ZERO;
        for (Object[] w : writes) {
            total = total.add((BigDecimal) w[4]);
        }
        return total;
    }

    // ------------------------------------------------------------------ charge

    @Test
    @DisplayName("a completed trip is charged and the ledger balances to zero")
    void chargeBalancesTheLedger() {
        when(provider.charge(any(), any())).thenReturn(new ProviderResult(true, "MOCK-1", null));

        service.charge(completedTrip(), "TRIP_FARE", null);

        List<Object[]> ledger = ledgerWrites();
        assertThat(ledger).hasSize(3);
        assertThat(ledger).extracting(w -> w[2]).containsExactly("CHARGE", "DRIVER_CREDIT", "PLATFORM_FEE");
        assertThat(ledgerSum(ledger)).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("the driver keeps eighty percent and the platform takes the rest")
    void eightyTwentySplit() {
        when(provider.charge(any(), any())).thenReturn(new ProviderResult(true, "MOCK-1", null));

        service.charge(completedTrip(), "TRIP_FARE", null);

        List<Object[]> ledger = ledgerWrites();
        assertThat((BigDecimal) ledger.get(0)[4]).isEqualByComparingTo(new BigDecimal("-234.80"));
        assertThat((BigDecimal) ledger.get(1)[4]).isEqualByComparingTo(new BigDecimal("187.84"));
        assertThat((BigDecimal) ledger.get(2)[4]).isEqualByComparingTo(new BigDecimal("46.96"));
    }

    @Test
    @DisplayName("a failed charge writes no ledger entries at all")
    void failedChargeWritesNoLedger() {
        when(provider.charge(any(), any())).thenReturn(new ProviderResult(false, "MOCK-1", "declined"));

        service.charge(completedTrip(), "TRIP_FARE", null);

        assertThat(ledgerWrites()).isEmpty();
    }

    @Test
    @DisplayName("a duplicate trip.completed does no work — the insert conflicts and the provider is never called")
    void duplicateChargeIsANoop() {
        updateResult = 0;  // "on conflict do nothing" matched an existing row

        service.charge(completedTrip(), "TRIP_FARE", null);

        verify(provider, never()).charge(any(), any());
        assertThat(ledgerWrites()).isEmpty();
    }

    @Test
    @DisplayName("an already-seen event is dropped before anything is charged")
    void replayedEventIsDropped() {
        when(pe.first(any())).thenReturn(false);

        service.event("""
                {"eventId":"%s","payload":{"status":"COMPLETED","tripId":"%s","riderId":"%s","driverId":"%s"}}
                """.formatted(UUID.randomUUID(), TRIP, RIDER, DRIVER));

        verify(provider, never()).charge(any(), any());
    }

    @Test
    @DisplayName("a cancellation with a fee is charged at the stated fee, not recalculated")
    void cancellationFeeIsTakenLiterally() {
        when(provider.charge(any(), any())).thenReturn(new ProviderResult(true, "MOCK-1", null));

        service.charge(completedTrip(), "CANCELLATION_FEE", new BigDecimal("30"));

        List<Object[]> ledger = ledgerWrites();
        assertThat((BigDecimal) ledger.get(0)[4]).isEqualByComparingTo(new BigDecimal("-30.00"));
        assertThat(ledgerSum(ledger)).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("a cancellation without a fee is not charged")
    void cancellationWithoutAFeeIsNotCharged() {
        service.event("""
                {"eventId":"%s","payload":{"status":"CANCELLED_BY_RIDER","tripId":"%s","riderId":"%s","driverId":"%s"}}
                """.formatted(UUID.randomUUID(), TRIP, RIDER, DRIVER));

        verify(provider, never()).charge(any(), any());
    }

    // ------------------------------------------------------------------ retry

    private void stubFailedPayment(UUID id, int attempts) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("trip_id", TRIP);
        row.put("rider_id", RIDER);
        row.put("driver_id", DRIVER);
        row.put("amount", new BigDecimal("234.80"));
        row.put("status", "FAILED");
        row.put("attempts", attempts);
        when(db.queryForList(eq("select * from payments where id=? for update"), eq(id)))
                .thenReturn(List.of(row));
        when(db.queryForMap(anyString(), eq(id))).thenReturn(row);
    }

    @Test
    @DisplayName("a payment that succeeds on retry writes the ledger, or the books never balance")
    void retrySuccessMustWriteTheLedger() {
        UUID id = UUID.randomUUID();
        stubFailedPayment(id, 1);
        when(provider.charge(any(), any())).thenReturn(new ProviderResult(true, "MOCK-2", null));

        service.retry(id);

        List<Object[]> ledger = ledgerWrites();
        assertThat(ledger)
                .as("a succeeded payment with no ledger entries is money that exists nowhere")
                .hasSize(3);
        assertThat(ledgerSum(ledger)).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("a retry that fails again writes no ledger entries")
    void retryFailureWritesNoLedger() {
        UUID id = UUID.randomUUID();
        stubFailedPayment(id, 1);
        when(provider.charge(any(), any())).thenReturn(new ProviderResult(false, "MOCK-2", "declined again"));

        service.retry(id);

        assertThat(ledgerWrites()).isEmpty();
    }

    @Test
    @DisplayName("only a failed payment may be retried")
    void retryRefusesASucceededPayment() {
        UUID id = UUID.randomUUID();
        Map<String, Object> row = new HashMap<>(Map.of(
                "id", id, "status", "SUCCEEDED", "attempts", 1, "amount", new BigDecimal("10.00")));
        when(db.queryForList(anyString(), eq(id))).thenReturn(List.of(row));

        assertThatThrownBy(() -> service.retry(id))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("cannot be retried");
    }

    @Test
    @DisplayName("a payment that has already been attempted three times is not retried again")
    void retryIsCappedAtThreeAttempts() {
        UUID id = UUID.randomUUID();
        stubFailedPayment(id, 3);

        assertThatThrownBy(() -> service.retry(id)).isInstanceOf(ApiException.class);
        verify(provider, never()).charge(any(), any());
    }

    @Test
    @DisplayName("retrying a payment that does not exist is a 404, not a crash")
    void retryUnknownPayment() {
        UUID id = UUID.randomUUID();
        when(db.queryForList(anyString(), eq(id))).thenReturn(List.of());

        assertThatThrownBy(() -> service.retry(id))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not found");
    }

    // ------------------------------------------------------------------ refund

    private void stubSucceededPayment(UUID id, String amount, String alreadyRefunded) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("trip_id", TRIP);
        row.put("rider_id", RIDER);
        row.put("driver_id", DRIVER);
        row.put("amount", new BigDecimal(amount));
        row.put("status", "SUCCEEDED");
        row.put("attempts", 1);
        when(db.queryForList(eq("select * from payments where id=? for update"), eq(id)))
                .thenReturn(List.of(row));
        when(db.queryForObject(anyString(), eq(BigDecimal.class), eq(id)))
                .thenReturn(new BigDecimal(alreadyRefunded));
    }

    private void noStoredIdempotencyKey() {
        when(db.queryForList(
                eq("select response_body,status_code from idempotency_keys where key=?"),
                (Object[]) any())).thenReturn(List.of());
    }

    private static final String REASON = "rider complained about the route taken";

    @Test
    @DisplayName("a full refund reverses the ledger and leaves the books balanced")
    void fullRefundBalances() {
        UUID id = UUID.randomUUID();
        noStoredIdempotencyKey();
        stubSucceededPayment(id, "234.80", "0");

        service.refund(id, new BigDecimal("234.80"), REASON, ADMIN, "key-1");

        List<Object[]> ledger = ledgerWrites();
        assertThat(ledger).hasSize(3);
        assertThat(ledgerSum(ledger)).isEqualByComparingTo(BigDecimal.ZERO);
        // The rider is credited back, the driver and the platform give their shares up.
        assertThat((BigDecimal) ledger.get(0)[4]).isEqualByComparingTo(new BigDecimal("234.80"));
        assertThat((BigDecimal) ledger.get(1)[4]).isEqualByComparingTo(new BigDecimal("-187.84"));
        assertThat((BigDecimal) ledger.get(2)[4]).isEqualByComparingTo(new BigDecimal("-46.96"));
    }

    @Test
    @DisplayName("a refund larger than what remains is refused")
    void refundCannotExceedRemaining() {
        UUID id = UUID.randomUUID();
        noStoredIdempotencyKey();
        stubSucceededPayment(id, "234.80", "200.00");

        assertThatThrownBy(() -> service.refund(id, new BigDecimal("100.00"), REASON, ADMIN, "key-2"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Exceeds refundable");
    }

    @Test
    @DisplayName("a zero or negative refund is refused")
    void refundMustBePositive() {
        UUID id = UUID.randomUUID();
        noStoredIdempotencyKey();
        stubSucceededPayment(id, "234.80", "0");

        assertThatThrownBy(() -> service.refund(id, BigDecimal.ZERO, REASON, ADMIN, "k"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.refund(id, new BigDecimal("-5"), REASON, ADMIN, "k"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("a refund without an idempotency key is refused before anything is written")
    void refundNeedsAnIdempotencyKey() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> service.refund(id, BigDecimal.TEN, REASON, ADMIN, null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Idempotency-Key");
        assertThatThrownBy(() -> service.refund(id, BigDecimal.TEN, REASON, ADMIN, "  "))
                .isInstanceOf(ApiException.class);
        assertThat(ledgerWrites()).isEmpty();
    }

    @Test
    @DisplayName("a refund reason shorter than ten characters is refused")
    void refundReasonIsValidated() {
        UUID id = UUID.randomUUID();
        noStoredIdempotencyKey();
        stubSucceededPayment(id, "234.80", "0");

        assertThatThrownBy(() -> service.refund(id, BigDecimal.TEN, "too short", ADMIN, "k"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Reason");
        assertThatThrownBy(() -> service.refund(id, BigDecimal.TEN, "x".repeat(201), ADMIN, "k"))
                .isInstanceOf(ApiException.class);
    }

    @Test
    @DisplayName("a payment that was never charged cannot be refunded")
    void refundRefusesAFailedPayment() {
        UUID id = UUID.randomUUID();
        noStoredIdempotencyKey();
        Map<String, Object> row = new HashMap<>(Map.of(
                "id", id, "status", "FAILED", "amount", new BigDecimal("10.00")));
        when(db.queryForList(eq("select * from payments where id=? for update"), eq(id)))
                .thenReturn(List.of(row));

        assertThatThrownBy(() -> service.refund(id, BigDecimal.ONE, REASON, ADMIN, "k"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("not succeeded");
    }

    @Test
    @DisplayName("replaying the same key against the same payment returns the stored response")
    void idempotentReplayReturnsTheStoredBody() {
        UUID id = UUID.randomUUID();
        when(db.queryForList(
                eq("select response_body,status_code from idempotency_keys where key=?"),
                (Object[]) any()))
                .thenReturn(List.of(Map.of(
                        "response_body", "{\"refundId\":\"r-1\",\"paymentId\":\"%s\",\"status\":\"COMPLETED\"}"
                                .formatted(id),
                        "status_code", 200)));

        Map<String, Object> body = service.refund(id, BigDecimal.TEN, REASON, ADMIN, "key-replayed");

        assertThat(body).containsEntry("refundId", "r-1");
        assertThat(ledgerWrites()).as("a replay must not write a second refund").isEmpty();
    }

    @Test
    @DisplayName("the same key against a different payment must not return the first payment's refund")
    void idempotencyKeyIsScopedToThePayment() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        when(db.queryForList(
                eq("select response_body,status_code from idempotency_keys where key=?"),
                (Object[]) any()))
                .thenReturn(List.of(Map.of(
                        "response_body", "{\"refundId\":\"r-1\",\"paymentId\":\"%s\",\"status\":\"COMPLETED\"}"
                                .formatted(first),
                        "status_code", 200)));
        stubSucceededPayment(second, "100.00", "0");

        assertThatThrownBy(() -> service.refund(second, BigDecimal.TEN, REASON, ADMIN, "key-reused"))
                .as("returning the first payment's refund for a second payment is a silent wrong answer")
                .isInstanceOf(ApiException.class);
    }
}
