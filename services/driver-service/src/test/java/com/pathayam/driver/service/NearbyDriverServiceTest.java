package com.pathayam.driver.service;

import com.pathayam.driver.dto.NearbyDriverResponse;
import com.pathayam.driver.repo.DriverLocationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

class NearbyDriverServiceTest {

    @Mock
    private DriverLocationRepository driverLocationRepository;

    private NearbyDriverService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new NearbyDriverService(driverLocationRepository);
    }

    private DriverLocationRepository.NearbyRow row(UUID driverId, double lat, double lon, int ratingSum,
                                                     int ratingCount, String vehicleType) {
        return new DriverLocationRepository.NearbyRow() {
            public UUID getDriver_id() {
                return driverId;
            }

            public int getRating_sum() {
                return ratingSum;
            }

            public int getRating_count() {
                return ratingCount;
            }

            public double getLatitude() {
                return lat;
            }

            public double getLongitude() {
                return lon;
            }

            public Timestamp getRecorded_at() {
                return Timestamp.from(java.time.Instant.now());
            }

            public String getVehicle_type() {
                return vehicleType;
            }
        };
    }

    @Test
    void oversizedRadiusIsClampedToTwenty() {
        // edge case B43: radiusKm=500 clamped to 20; a candidate ~50km away must be excluded
        UUID nearId = UUID.randomUUID();
        UUID farId = UUID.randomUUID();
        // ~0.09 deg lat ~= 10km away (well within 20km)
        var near = row(nearId, 23.87, 90.42, 20, 4, "CAR");
        // ~0.6 deg lat ~= ~67km away (outside the clamped 20km radius)
        var far = row(farId, 24.4, 90.42, 20, 4, "CAR");

        when(driverLocationRepository.findNearbyCandidates(anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                anyDouble(), anyDouble(), any())).thenReturn(List.of(near, far));

        List<NearbyDriverResponse> result = service.findNearby(23.78, 90.42, 500.0, null, null);

        assertThat(result).extracting(NearbyDriverResponse::driverId).containsExactly(nearId);
    }

    @Test
    void resultsAreSortedByAscendingDistance() {
        UUID far = UUID.randomUUID();
        UUID near = UUID.randomUUID();
        var farRow = row(far, 23.83, 90.42, 20, 4, "CAR");
        var nearRow = row(near, 23.79, 90.42, 20, 4, "CAR");

        when(driverLocationRepository.findNearbyCandidates(anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                anyDouble(), anyDouble(), any())).thenReturn(List.of(farRow, nearRow));

        List<NearbyDriverResponse> result = service.findNearby(23.78, 90.42, 10.0, null, null);

        assertThat(result).extracting(NearbyDriverResponse::driverId).containsExactly(near, far);
    }

    @Test
    void unratedDriverShowsNullRating() {
        UUID id = UUID.randomUUID();
        var unrated = row(id, 23.79, 90.42, 0, 0, "CAR");
        when(driverLocationRepository.findNearbyCandidates(anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                anyDouble(), anyDouble(), any())).thenReturn(List.of(unrated));

        List<NearbyDriverResponse> result = service.findNearby(23.78, 90.42, 10.0, null, null);

        assertThat(result.get(0).rating()).isNull();
    }
}
