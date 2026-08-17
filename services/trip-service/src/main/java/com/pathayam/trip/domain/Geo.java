package com.pathayam.trip.domain;

public final class Geo {

    private Geo() {}

    public static double distanceKm(double a, double b, double c, double d) {
        double r = 6371.0088;
        double p1 = Math.toRadians(a);
        double p2 = Math.toRadians(c);
        double dp = Math.toRadians(c - a);
        double dl = Math.toRadians(d - b);
        double x = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.atan2(Math.sqrt(x), Math.sqrt(1 - x));
    }

    /** Alias used by TripService route tracking. */
    public static double km(double lat1, double lon1, double lat2, double lon2) {
        return distanceKm(lat1, lon1, lat2, lon2);
    }
}