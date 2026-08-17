package com.pathayam.driver.messaging;

/** Frozen routing keys on the pathayam.events topic exchange (CONTRACTS.md §7.2). */
public final class RoutingKeys {

    public static final String EXCHANGE = "pathayam.events";
    public static final String DEAD_LETTER_EXCHANGE = "pathayam.events.dlx";

    // Produced by Driver Service
    public static final String DRIVER_AVAILABILITY_CHANGED = "pathayam.driver.availability.changed";
    public static final String DRIVER_LOCATION_UPDATED = "pathayam.driver.location.updated";

    // Consumed by Driver Service
    public static final String RIDE_MATCHED = "pathayam.ride.matched";
    public static final String TRIP_STATUS_CHANGED = "pathayam.trip.status.changed";
    public static final String TRIP_RATED = "pathayam.trip.rated";
    public static final String PAYMENT_SETTLED = "pathayam.payment.settled";

    private RoutingKeys() {
    }
}
