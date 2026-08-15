package com.pathayam.driver.repo;

import com.pathayam.driver.domain.DriverLocation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DriverLocationRepository extends JpaRepository<DriverLocation, UUID> {

    Optional<DriverLocation> findByDriverId(UUID driverId);

    /**
     * Bounding-box prefilter (arham_apon_utsho.md §3.6). The exact haversine
     * distance, sorting, and limiting happen in Java after this query - see
     * NearbyDriverService.
     */
    @Query(value = "select d.id as driver_id, d.rating_sum as rating_sum, d.rating_count as rating_count, "
            + "l.latitude as latitude, l.longitude as longitude, l.recorded_at as recorded_at, "
            + "v.vehicle_type as vehicle_type "
            + "from driver_locations l "
            + "join drivers d on d.id = l.driver_id "
            + "join vehicles v on v.driver_id = d.id and v.is_primary = true "
            + "where d.availability = 'AVAILABLE' "
            + "and d.verification_status = 'VERIFIED' "
            + "and l.recorded_at > now() - interval '60 seconds' "
            + "and l.latitude between :minLat and :maxLat "
            + "and (l.longitude between :minLon1 and :maxLon1 or l.longitude between :minLon2 and :maxLon2) "
            + "and (:vehicleType is null or v.vehicle_type = :vehicleType) "
            + "limit 500", nativeQuery = true)
    List<NearbyRow> findNearbyCandidates(@Param("minLat") double minLat, @Param("maxLat") double maxLat,
                                          @Param("minLon1") double minLon1, @Param("maxLon1") double maxLon1,
                                          @Param("minLon2") double minLon2, @Param("maxLon2") double maxLon2,
                                          @Param("vehicleType") String vehicleType);

    interface NearbyRow {
        UUID getDriver_id();

        int getRating_sum();

        int getRating_count();

        double getLatitude();

        double getLongitude();

        java.sql.Timestamp getRecorded_at();

        String getVehicle_type();
    }
}
