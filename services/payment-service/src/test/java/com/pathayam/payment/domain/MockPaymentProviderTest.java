package com.pathayam.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The mock provider stands in for a payment gateway during the demo. What matters is
 * that it is *deterministic* — the same payment id must always get the same answer, or a
 * retry would flip a failure into a success and the saga tests would be noise.
 */
class MockPaymentProviderTest {

    private static final Money TEN = Money.bdt(BigDecimal.TEN);

    private static MockPaymentProvider provider(int failurePercent) {
        MockPaymentProvider p = new MockPaymentProvider();
        p.failure = failurePercent;
        p.latency = 0;
        return p;
    }

    @Test
    @DisplayName("with no configured failure rate every charge succeeds")
    void alwaysSucceedsAtZero() {
        MockPaymentProvider p = provider(0);
        for (int i = 0; i < 200; i++) {
            assertThat(p.charge(UUID.randomUUID(), TEN).success()).isTrue();
        }
    }

    @Test
    @DisplayName("at a hundred percent every charge fails, with a reason")
    void alwaysFailsAtHundred() {
        MockPaymentProvider p = provider(100);
        for (int i = 0; i < 200; i++) {
            var result = p.charge(UUID.randomUUID(), TEN);
            assertThat(result.success()).isFalse();
            assertThat(result.reason()).isNotBlank();
        }
    }

    @Test
    @DisplayName("the same payment id always gets the same answer")
    void deterministic() {
        MockPaymentProvider p = provider(50);
        UUID id = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
        boolean first = p.charge(id, TEN).success();
        for (int i = 0; i < 20; i++) {
            assertThat(p.charge(id, TEN).success()).isEqualTo(first);
            assertThat(p.charge(id, TEN).providerRef()).isEqualTo(p.charge(id, TEN).providerRef());
        }
    }

    @Test
    @DisplayName("a retry of a failed charge does not silently succeed on the same id")
    void retryOfTheSameIdIsStable() {
        MockPaymentProvider p = provider(100);
        UUID id = UUID.randomUUID();
        assertThat(p.charge(id, TEN).success()).isFalse();
        assertThat(p.charge(id, TEN).success()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {10, 25, 50, 75})
    @DisplayName("the failure rate is roughly the configured percentage across many ids")
    void failureRateIsApproximatelyHonoured(int percent) {
        MockPaymentProvider p = provider(percent);
        long failures = IntStream.range(0, 4000)
                .filter(i -> !p.charge(UUID.randomUUID(), TEN).success())
                .count();
        double observed = failures * 100.0 / 4000;
        assertThat(observed).isCloseTo(percent, org.assertj.core.data.Offset.offset(4.0));
    }

    @Test
    @DisplayName("the provider reference is derived from the payment id, so it can be traced back")
    void providerRefIsTraceable() {
        MockPaymentProvider p = provider(0);
        UUID id = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
        assertThat(p.charge(id, TEN).providerRef()).isEqualTo("MOCK-aaaaaaaa");
    }

    @Test
    @DisplayName("a successful charge carries no failure reason")
    void successHasNoReason() {
        assertThat(provider(0).charge(UUID.randomUUID(), TEN).reason()).isNull();
    }

    @Test
    @DisplayName("the bucket is never negative, so a negative hash cannot skip the failure check")
    void negativeHashIsHandled() {
        // Math.floorMod rather than %, or roughly half of all ids would land below zero
        // and never be compared against the failure rate at all.
        MockPaymentProvider p = provider(100);
        long succeeded = IntStream.range(0, 2000)
                .filter(i -> p.charge(UUID.randomUUID(), TEN).success())
                .count();
        assertThat(succeeded).isZero();
    }
}
