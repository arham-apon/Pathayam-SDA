package com.pathayam.rider.messaging;

/** Frozen routing keys on the pathayam.events topic exchange (CONTRACTS.md §7.2). */
public final class RoutingKeys {

    public static final String EXCHANGE = "pathayam.events";
    public static final String DEAD_LETTER_EXCHANGE = "pathayam.events.dlx";

    // Produced by Rider Service
    public static final String RIDE_REQUESTED = "pathayam.ride.requested";
    public static final String RIDE_CANCELLED = "pathayam.ride.cancelled";

    // Consumed by Rider Service
    public static final String RIDE_MATCHED = "pathayam.ride.matched";
    public static final String RIDE_NO_DRIVER_FOUND = "pathayam.ride.no_driver_found";
    public static final String TRIP_STATUS_CHANGED = "pathayam.trip.status.changed";
    public static final String TRIP_RATED = "pathayam.trip.rated";
    public static final String PAYMENT_SETTLED = "pathayam.payment.settled";

    private RoutingKeys() {
    }
}
