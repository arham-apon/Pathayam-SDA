package com.pathayam.driver.domain;

import java.util.Locale;

/**
 * Mirrors the Trip Service (package C) state machine for the read model only.
 * See the rider-service equivalent for the reasoning behind PAYMENT_FAILED
 * sharing COMPLETED's ordinal.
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

    /**
     * Terminal from the driver's perspective: arham_apon_utsho.md §3.8 frees the driver on
     * COMPLETED, not just PAID - the driver is available for a new match as soon as the ride
     * itself ends, without waiting for payment to settle. PAID/PAYMENT_FAILED remain terminal
     * too so a driver stuck mid-refund flow (or replayed events) still resolves to freed.
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == PAID || this == PAYMENT_FAILED || name().startsWith("CANCELLED_");
    }

    public boolean countsAsCompletedTrip() {
        return this == COMPLETED || this == PAID;
    }

    public static TripHistoryStatus fromWire(String value) {
        return TripHistoryStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
    }
}
