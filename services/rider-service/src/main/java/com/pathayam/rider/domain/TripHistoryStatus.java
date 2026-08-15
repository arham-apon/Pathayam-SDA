package com.pathayam.rider.domain;

import java.util.Locale;

/**
 * Mirrors the Trip Service (package C) state machine for the read model only.
 * The ordinal here guards against out-of-order AMQP delivery: an incoming
 * status whose ordinal is lower than the one already stored is ignored.
 * PAYMENT_FAILED shares COMPLETED's ordinal (4) because it can only be
 * reached from COMPLETED and both may legally precede PAID (5); treating it
 * as strictly higher than COMPLETED would let a replay of COMPLETED after
 * PAYMENT_FAILED illegally revert the row, and treating it as lower would let
 * a replayed COMPLETED re-overwrite a PAYMENT_FAILED row.
 */
public enum TripHistoryStatus {
    MATCHED(1),
    DRIVER_ARRIVED(2),
    ONGOING(3),
    COMPLETED(4),
    PAYMENT_FAILED(4),
    PAID(5),
    CANCELLED_BY_RIDER(9),
    CANCELLED_BY_DRIVER(9),
    CANCELLED_BY_SYSTEM(9);

    private final int ordinalRank;

    TripHistoryStatus(int ordinalRank) {
        this.ordinalRank = ordinalRank;
    }

    public int rank() {
        return ordinalRank;
    }

    public boolean isTerminal() {
        return this == PAID || this == PAYMENT_FAILED || name().startsWith("CANCELLED_");
    }

    public boolean countsAsCompletedTrip() {
        return this == COMPLETED || this == PAID;
    }

    public static TripHistoryStatus fromWire(String value) {
        return TripHistoryStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
