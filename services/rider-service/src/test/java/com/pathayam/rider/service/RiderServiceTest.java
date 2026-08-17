package com.pathayam.rider.service;

import com.pathayam.rider.domain.Rider;
import com.pathayam.rider.dto.RiderProfileResponse;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RiderServiceTest {

    @Test
    void unratedRiderShowsNullRatingNeverZero() {
        // edge case B17: no divide-by-zero, and never 0.0 for an unrated rider
        Rider rider = new Rider(UUID.randomUUID(), "Rahim Uddin", "+8801711223344", "r@example.com", "Gulshan 1");
        RiderProfileResponse response = RiderService.toResponse(rider);
        assertThat(response.rating()).isNull();
        assertThat(response.ratingCount()).isEqualTo(0);
    }

    @Test
    void ratedRiderAveragesRoundedToTwoDecimalPlaces() {
        Rider rider = new Rider(UUID.randomUUID(), "Rahim Uddin", "+8801711223344", "r@example.com", "Gulshan 1");
        rider.addRating(5);
        rider.addRating(4);
        rider.addRating(5);
        RiderProfileResponse response = RiderService.toResponse(rider);
        assertThat(response.rating()).isEqualTo(4.67);
        assertThat(response.ratingCount()).isEqualTo(3);
    }
}
