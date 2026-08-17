package com.pathayam.driver.ws;

import java.time.Instant;
import java.util.UUID;

/** Payload broadcast to /topic/trip/{tripId}/driver-location (arham_apon_utsho.md §3.7). */
public record DriverLocationBroadcastMessage(
        UUID driverId,
        double latitude,
        double longitude,
        Double headingDegrees,
        Double speedKph,
        Instant recordedAt
) {
}
