package com.pathayam.rider.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TripHistoryStatusTest {

    @Test
    void ordinalNeverAllowsARegressionFromCompletedToOngoing() {
        // edge case B14: COMPLETED then a replayed ONGOING must not move the stored status backwards
        assertThat(TripHistoryStatus.ONGOING.rank()).isLessThan(TripHistoryStatus.COMPLETED.rank());
    }

    @Test
    void cancelledStatesOutrankEveryActiveState() {
        for (TripHistoryStatus s : new TripHistoryStatus[]{TripHistoryStatus.MATCHED, TripHistoryStatus.DRIVER_ARRIVED,
                TripHistoryStatus.ONGOING, TripHistoryStatus.COMPLETED, TripHistoryStatus.PAID}) {
            assertThat(TripHistoryStatus.CANCELLED_BY_RIDER.rank()).isGreaterThanOrEqualTo(s.rank());
        }
    }

    @Test
    void onlyCompletedAndPaidCountAsCompletedTrips() {
        assertThat(TripHistoryStatus.COMPLETED.countsAsCompletedTrip()).isTrue();
        assertThat(TripHistoryStatus.PAID.countsAsCompletedTrip()).isTrue();
        assertThat(TripHistoryStatus.CANCELLED_BY_RIDER.countsAsCompletedTrip()).isFalse();
        assertThat(TripHistoryStatus.CANCELLED_BY_DRIVER.countsAsCompletedTrip()).isFalse();
        assertThat(TripHistoryStatus.CANCELLED_BY_SYSTEM.countsAsCompletedTrip()).isFalse();
        assertThat(TripHistoryStatus.ONGOING.countsAsCompletedTrip()).isFalse();
    }

    @Test
    void fromWireIsCaseInsensitive() {
        assertThat(TripHistoryStatus.fromWire("completed")).isEqualTo(TripHistoryStatus.COMPLETED);
        assertThat(TripHistoryStatus.fromWire("CANCELLED_BY_RIDER")).isEqualTo(TripHistoryStatus.CANCELLED_BY_RIDER);
    }
}
