package com.pathayam.rider.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RideRequestTest {

    private RideRequest newPendingRequest() {
        return new RideRequest(UUID.randomUUID(), UUID.randomUUID(),
                23.780636, 90.419325, "Gulshan 1",
                23.750890, 90.393500, "Dhanmondi 27",
                VehicleType.CAR, new BigDecimal("6.482"), new BigDecimal("224.60"));
    }

    @Test
    void newRequestStartsPending() {
        RideRequest r = newPendingRequest();
        assertThat(r.getStatus()).isEqualTo(RideRequestStatus.PENDING);
        assertThat(r.isPending()).isTrue();
        assertThat(r.getResolvedAt()).isNull();
    }

    @Test
    void pendingToMatchedSetsTripAndDriverAndResolvedAt() {
        RideRequest r = newPendingRequest();
        UUID tripId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();

        r.markMatched(tripId, driverId);

        assertThat(r.getStatus()).isEqualTo(RideRequestStatus.MATCHED);
        assertThat(r.getMatchedTripId()).isEqualTo(tripId);
        assertThat(r.getMatchedDriverId()).isEqualTo(driverId);
        assertThat(r.getResolvedAt()).isNotNull();
        assertThat(r.isPending()).isFalse();
    }

    @Test
    void pendingToNoDriverFoundSetsResolvedAt() {
        RideRequest r = newPendingRequest();
        r.markNoDriverFound();
        assertThat(r.getStatus()).isEqualTo(RideRequestStatus.NO_DRIVER_FOUND);
        assertThat(r.getResolvedAt()).isNotNull();
    }

    @Test
    void pendingToCancelledStoresReasonAndResolvedAt() {
        RideRequest r = newPendingRequest();
        r.markCancelled(CancelReason.RIDER_CHANGED_MIND);
        assertThat(r.getStatus()).isEqualTo(RideRequestStatus.CANCELLED);
        assertThat(r.getCancelReason()).isEqualTo(CancelReason.RIDER_CHANGED_MIND);
        assertThat(r.getResolvedAt()).isNotNull();
    }
}
