package com.pathayam.trip.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The state machine is the only thing standing between a rider and a trip that goes
 * straight from MATCHED to PAID without anybody driving anywhere, so every legal edge is
 * pinned and everything not listed is asserted illegal rather than left to assumption.
 */
class TripStateMachineTest {

    private final TripStateMachine sm = new TripStateMachine();

    /** Every transition the trip lifecycle is allowed to make, and nothing else. */
    private static final Set<String> LEGAL = Set.of(
            "MATCHED->DRIVER_ARRIVED",
            "MATCHED->CANCELLED_BY_RIDER",
            "MATCHED->CANCELLED_BY_DRIVER",
            "MATCHED->CANCELLED_BY_SYSTEM",
            "DRIVER_ARRIVED->ONGOING",
            "DRIVER_ARRIVED->CANCELLED_BY_RIDER",
            "DRIVER_ARRIVED->CANCELLED_BY_DRIVER",
            "DRIVER_ARRIVED->CANCELLED_BY_SYSTEM",
            "ONGOING->COMPLETED",
            "ONGOING->CANCELLED_BY_RIDER",
            "ONGOING->CANCELLED_BY_SYSTEM",
            "COMPLETED->PAID",
            "COMPLETED->PAYMENT_FAILED",
            "PAYMENT_FAILED->PAID");

    @Test
    @DisplayName("the happy path walks MATCHED to PAID one step at a time")
    void happyPath() {
        assertThat(sm.legal(TripStatus.MATCHED, TripStatus.DRIVER_ARRIVED)).isTrue();
        assertThat(sm.legal(TripStatus.DRIVER_ARRIVED, TripStatus.ONGOING)).isTrue();
        assertThat(sm.legal(TripStatus.ONGOING, TripStatus.COMPLETED)).isTrue();
        assertThat(sm.legal(TripStatus.COMPLETED, TripStatus.PAID)).isTrue();
    }

    @Test
    @DisplayName("every pair not on the list is refused")
    void exhaustive() {
        for (TripStatus from : TripStatus.values()) {
            for (TripStatus to : TripStatus.values()) {
                boolean expected = LEGAL.contains(from + "->" + to);
                assertThat(sm.legal(from, to))
                        .as("%s -> %s", from, to)
                        .isEqualTo(expected);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(TripStatus.class)
    @DisplayName("no status may transition to itself, so a replayed event cannot re-fire side effects")
    void noSelfTransition(TripStatus status) {
        assertThat(sm.legal(status, status)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = TripStatus.class,
            names = {"PAID", "CANCELLED_BY_RIDER", "CANCELLED_BY_DRIVER", "CANCELLED_BY_SYSTEM"})
    @DisplayName("terminal statuses have no way out")
    void terminalStatusesAreTerminal(TripStatus terminal) {
        for (TripStatus to : TripStatus.values()) {
            assertThat(sm.legal(terminal, to)).as("%s -> %s", terminal, to).isFalse();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "MATCHED,ONGOING",          // never arrived
            "MATCHED,COMPLETED",        // never drove
            "MATCHED,PAID",             // never happened at all
            "DRIVER_ARRIVED,COMPLETED", // never started
            "ONGOING,PAID",             // never completed
            "ONGOING,DRIVER_ARRIVED",   // backwards
            "COMPLETED,ONGOING",        // backwards
            "PAID,PAYMENT_FAILED",      // a settled trip cannot unsettle
    })
    @DisplayName("no step may be skipped and no step may be undone")
    void refusesSkipsAndReversals(TripStatus from, TripStatus to) {
        assertThat(sm.legal(from, to)).isFalse();
    }

    @Test
    @DisplayName("a driver may not cancel a trip that is already under way")
    void driverCannotCancelOngoing() {
        assertThat(sm.legal(TripStatus.ONGOING, TripStatus.CANCELLED_BY_DRIVER)).isFalse();
        // The rider and the system still can — abandoning a moving trip has to be possible.
        assertThat(sm.legal(TripStatus.ONGOING, TripStatus.CANCELLED_BY_RIDER)).isTrue();
        assertThat(sm.legal(TripStatus.ONGOING, TripStatus.CANCELLED_BY_SYSTEM)).isTrue();
    }

    @Test
    @DisplayName("a failed payment can be retried but a completed trip cannot be re-completed")
    void paymentRetry() {
        assertThat(sm.legal(TripStatus.COMPLETED, TripStatus.PAYMENT_FAILED)).isTrue();
        assertThat(sm.legal(TripStatus.PAYMENT_FAILED, TripStatus.PAID)).isTrue();
        assertThat(sm.legal(TripStatus.PAYMENT_FAILED, TripStatus.PAYMENT_FAILED)).isFalse();
        assertThat(sm.legal(TripStatus.PAYMENT_FAILED, TripStatus.COMPLETED)).isFalse();
    }

    @Test
    @DisplayName("a cancelled trip is never billed")
    void cancelledIsNeverBilled() {
        for (TripStatus cancelled : EnumSet.of(TripStatus.CANCELLED_BY_RIDER,
                TripStatus.CANCELLED_BY_DRIVER, TripStatus.CANCELLED_BY_SYSTEM)) {
            assertThat(sm.legal(cancelled, TripStatus.PAID)).isFalse();
            assertThat(sm.legal(cancelled, TripStatus.COMPLETED)).isFalse();
        }
    }

    @Test
    @DisplayName("every status appears in the table, so a new one cannot be silently unreachable")
    void everyStatusIsAccountedFor() {
        for (TripStatus status : TripStatus.values()) {
            boolean hasOutgoing = false;
            boolean hasIncoming = false;
            for (TripStatus other : TripStatus.values()) {
                hasOutgoing |= sm.legal(status, other);
                hasIncoming |= sm.legal(other, status);
            }
            assertThat(hasOutgoing || hasIncoming)
                    .as("%s is neither reachable nor escapable", status)
                    .isTrue();
        }
    }
}
