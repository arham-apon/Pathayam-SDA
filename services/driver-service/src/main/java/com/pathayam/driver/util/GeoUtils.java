package com.pathayam.driver.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Frozen haversine formula from CONTRACTS.md §2 / arham_apon_utsho.md §1.3. */
public final class GeoUtils {

    private static final double EARTH_RADIUS_KM = 6371.0088;

    private GeoUtils() {
    }

    public static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dp = Math.toRadians(lat2 - lat1);
        double dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * EARTH_RADIUS_KM * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public static BigDecimal roundKm(double km) {
        return BigDecimal.valueOf(km).setScale(3, RoundingMode.HALF_UP);
    }

    /**
     * Bounding box for a radius search, with pole clamping (edge case B40) and
     * antimeridian wrap detection (edge case B41).
     */
    public static BoundingBox boundingBox(double centerLat, double centerLon, double radiusKm) {
        double latDelta = radiusKm / 111.32;
        double lonDelta;
        if (Math.abs(centerLat) > 89.0) {
            // Near a pole, a line of longitude converges to a point; cos(latitude) ~ 0 would blow lonDelta up
            // to Infinity. Clamping to 180 covers the full circle of longitude instead of dividing by ~zero.
            lonDelta = 180.0;
        } else {
            lonDelta = radiusKm / (111.32 * Math.cos(Math.toRadians(centerLat)));
        }

        double minLat = Math.max(-90.0, centerLat - latDelta);
        double maxLat = Math.min(90.0, centerLat + latDelta);
        double minLon = centerLon - lonDelta;
        double maxLon = centerLon + lonDelta;

        if (minLon < -180.0) {
            // Wraps past the antimeridian on the west side: split into [minLon+360, 180] and [-180, maxLon].
            return new BoundingBox(minLat, maxLat, minLon + 360.0, 180.0, -180.0, Math.min(maxLon, 180.0));
        }
        if (maxLon > 180.0) {
            // Wraps past the antimeridian on the east side: split into [minLon, 180] and [-180, maxLon-360].
            return new BoundingBox(minLat, maxLat, Math.max(minLon, -180.0), 180.0, -180.0, maxLon - 360.0);
        }
        // No wrap: disable the second range with an inverted (always-false) interval.
        return new BoundingBox(minLat, maxLat, minLon, maxLon, 1.0, -1.0);
    }

    public record BoundingBox(double minLat, double maxLat, double minLon1, double maxLon1, double minLon2,
                               double maxLon2) {
    }
}
