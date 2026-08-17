package com.pathayam.driver.service;

import com.pathayam.driver.dto.NearbyDriverResponse;
import com.pathayam.driver.repo.DriverLocationRepository;
import com.pathayam.driver.util.EnumParsers;
import com.pathayam.driver.util.GeoUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;

/**
 * GET /drivers/nearby (arham_apon_utsho.md §3.6). No PostGIS: a SQL
 * bounding-box prefilter narrows the candidate set to at most 500 rows, then
 * the exact haversine distance is computed, filtered, and sorted in Java.
 */
@Service
public class NearbyDriverService {

    private static final double DEFAULT_RADIUS_KM = 3.0;
    private static final double MAX_RADIUS_KM = 20.0;
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final DriverLocationRepository driverLocationRepository;

    public NearbyDriverService(DriverLocationRepository driverLocationRepository) {
        this.driverLocationRepository = driverLocationRepository;
    }

    @Transactional(readOnly = true)
    public List<NearbyDriverResponse> findNearby(double latitude, double longitude, Double radiusKmParam,
                                                  String vehicleTypeParam, Integer limitParam) {
        double radiusKm = clampRadius(radiusKmParam);
        int limit = clampLimit(limitParam);
        String vehicleType = vehicleTypeParam != null && !vehicleTypeParam.isBlank()
                ? EnumParsers.parseVehicleType(vehicleTypeParam).name()
                : null;

        GeoUtils.BoundingBox box = GeoUtils.boundingBox(latitude, longitude, radiusKm);

        List<DriverLocationRepository.NearbyRow> candidates = driverLocationRepository.findNearbyCandidates(
                box.minLat(), box.maxLat(), box.minLon1(), box.maxLon1(), box.minLon2(), box.maxLon2(), vehicleType);

        return candidates.stream()
                .map(row -> {
                    double distanceKm = GeoUtils.distanceKm(latitude, longitude, row.getLatitude(),
                            row.getLongitude());
                    Double rating = row.getRating_count() == 0 ? null
                            : BigDecimal.valueOf(row.getRating_sum())
                                    .divide(BigDecimal.valueOf(row.getRating_count()), 2, RoundingMode.HALF_UP)
                                    .doubleValue();
                    return new NearbyDriverResponse(row.getDriver_id(), row.getLatitude(), row.getLongitude(),
                            GeoUtils.roundKm(distanceKm).doubleValue(), rating, row.getVehicle_type());
                })
                .filter(r -> r.distanceKm() <= radiusKm)
                .sorted(Comparator.comparingDouble(NearbyDriverResponse::distanceKm))
                .limit(limit)
                .toList();
    }

    private double clampRadius(Double requested) {
        if (requested == null || requested <= 0) {
            return DEFAULT_RADIUS_KM;
        }
        // edge case B43: radiusKm=500 clamped to 20
        return Math.min(requested, MAX_RADIUS_KM);
    }

    private int clampLimit(Integer requested) {
        if (requested == null || requested <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(requested, MAX_LIMIT);
    }
}
