package com.pathayam.driver.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "driver_locations")
public class DriverLocation {

    @Id
    @Column(name = "driver_id")
    private UUID driverId;

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    @Column(name = "heading_degrees")
    private Double headingDegrees;

    @Column(name = "speed_kph")
    private Double speedKph;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DriverLocation() {
    }

    public DriverLocation(UUID driverId, double latitude, double longitude, Double headingDegrees, Double speedKph,
                           Instant recordedAt) {
        this.driverId = driverId;
        this.latitude = latitude;
        this.longitude = longitude;
        this.headingDegrees = headingDegrees;
        this.speedKph = speedKph;
        this.recordedAt = recordedAt;
        this.updatedAt = Instant.now();
    }

    public void update(double latitude, double longitude, Double headingDegrees, Double speedKph,
                        Instant recordedAt) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.headingDegrees = headingDegrees;
        this.speedKph = speedKph;
        this.recordedAt = recordedAt;
        this.updatedAt = Instant.now();
    }

    public UUID getDriverId() {
        return driverId;
    }

    public double getLatitude() {
        return latitude;
    }

    public double getLongitude() {
        return longitude;
    }

    public Double getHeadingDegrees() {
        return headingDegrees;
    }

    public Double getSpeedKph() {
        return speedKph;
    }

    public Instant getRecordedAt() {
        return recordedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
