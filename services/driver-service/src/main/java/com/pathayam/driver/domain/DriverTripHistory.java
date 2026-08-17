package com.pathayam.driver.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "driver_trip_history")
public class DriverTripHistory {

    @Id
    @Column(name = "trip_id")
    private UUID tripId;

    @Column(name = "driver_id", nullable = false)
    private UUID driverId;

    @Column(name = "rider_id", nullable = false)
    private UUID riderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private TripHistoryStatus status;

    @Column(name = "distance_km", precision = 9, scale = 3)
    private BigDecimal distanceKm;

    @Column(name = "duration_seconds")
    private Integer durationSeconds;

    @Column(precision = 12, scale = 2)
    private BigDecimal fare;

    @Column(name = "driver_earnings", precision = 12, scale = 2)
    private BigDecimal driverEarnings;

    @Column(name = "cancellation_fee", precision = 12, scale = 2)
    private BigDecimal cancellationFee;

    @Column(name = "rider_rating_given")
    private Short riderRatingGiven;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DriverTripHistory() {
    }

    public DriverTripHistory(UUID tripId, UUID driverId, UUID riderId, TripHistoryStatus status) {
        this.tripId = tripId;
        this.driverId = driverId;
        this.riderId = riderId;
        this.status = status;
        this.updatedAt = Instant.now();
    }

    public void applyStatusChange(TripHistoryStatus newStatus, BigDecimal distanceKm, Integer durationSeconds,
                                   BigDecimal fare, BigDecimal cancellationFee, Instant startedAt, Instant endedAt) {
        this.status = newStatus;
        if (distanceKm != null) {
            this.distanceKm = distanceKm;
        }
        if (durationSeconds != null) {
            this.durationSeconds = durationSeconds;
        }
        if (fare != null) {
            this.fare = fare;
        }
        if (cancellationFee != null) {
            this.cancellationFee = cancellationFee;
        }
        if (startedAt != null) {
            this.startedAt = startedAt;
        }
        if (endedAt != null) {
            this.endedAt = endedAt;
        }
        this.updatedAt = Instant.now();
    }

    public void applyPaymentSucceeded(BigDecimal fare, BigDecimal driverEarnings) {
        this.fare = fare;
        this.driverEarnings = driverEarnings;
        this.updatedAt = Instant.now();
    }

    public void applyPaymentFailed() {
        this.driverEarnings = BigDecimal.ZERO.setScale(2, java.math.RoundingMode.HALF_UP);
        this.updatedAt = Instant.now();
    }

    /** Zeroes the credited earnings after the caller has already debited the driver's lifetime total by them. */
    public void applyPaymentRefunded() {
        this.driverEarnings = BigDecimal.ZERO.setScale(2, java.math.RoundingMode.HALF_UP);
        this.updatedAt = Instant.now();
    }

    public void applyRiderRatingGiven(short score) {
        this.riderRatingGiven = score;
        this.updatedAt = Instant.now();
    }

    public UUID getTripId() {
        return tripId;
    }

    public UUID getDriverId() {
        return driverId;
    }

    public UUID getRiderId() {
        return riderId;
    }

    public TripHistoryStatus getStatus() {
        return status;
    }

    public BigDecimal getDistanceKm() {
        return distanceKm;
    }

    public Integer getDurationSeconds() {
        return durationSeconds;
    }

    public BigDecimal getFare() {
        return fare;
    }

    public BigDecimal getDriverEarnings() {
        return driverEarnings;
    }

    public BigDecimal getCancellationFee() {
        return cancellationFee;
    }

    public Short getRiderRatingGiven() {
        return riderRatingGiven;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getEndedAt() {
        return endedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
