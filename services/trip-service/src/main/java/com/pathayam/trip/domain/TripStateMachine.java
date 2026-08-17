package com.pathayam.trip.domain;

import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class TripStateMachine {

    private final Map<TripStatus, Set<TripStatus>> m = Map.of(
            TripStatus.MATCHED,           Set.of(TripStatus.DRIVER_ARRIVED,
                                                  TripStatus.CANCELLED_BY_RIDER,
                                                  TripStatus.CANCELLED_BY_DRIVER,
                                                  TripStatus.CANCELLED_BY_SYSTEM),
            TripStatus.DRIVER_ARRIVED,    Set.of(TripStatus.ONGOING,
                                                  TripStatus.CANCELLED_BY_RIDER,
                                                  TripStatus.CANCELLED_BY_DRIVER,
                                                  TripStatus.CANCELLED_BY_SYSTEM),
            TripStatus.ONGOING,           Set.of(TripStatus.COMPLETED,
                                                  TripStatus.CANCELLED_BY_RIDER,
                                                  TripStatus.CANCELLED_BY_SYSTEM),
            TripStatus.COMPLETED,         Set.of(TripStatus.PAID, TripStatus.PAYMENT_FAILED),
            TripStatus.PAYMENT_FAILED,    Set.of(TripStatus.PAID),
            TripStatus.PAID,              Set.of(),
            TripStatus.CANCELLED_BY_RIDER,  Set.of(),
            TripStatus.CANCELLED_BY_DRIVER, Set.of(),
            TripStatus.CANCELLED_BY_SYSTEM, Set.of());

    public boolean legal(TripStatus a, TripStatus b) {
        return m.getOrDefault(a, Set.of()).contains(b);
    }
}