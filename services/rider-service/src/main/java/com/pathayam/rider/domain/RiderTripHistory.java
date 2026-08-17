package com.pathayam.rider.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "rider_trip_history")
public class RiderTripHistory {

    @Id
    @Column(name = "trip_id")
    private UUID tripId;

    @Column(name = "ride_request_id", nullable = false)
    private UUID rideRequestId;

    @Column(name = "rider_id", nullable = false)
    private UUID riderId;

    @Column(name = "driver_id", nullable = false)
    private UUID driverId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private TripHistoryStatus status;

    @Column(name = "pickup_address", length = 255)
    private String pickupAddress;

    @Column(name = "dropoff_address", length = 255)
    private String dropoffAddress;

    @Column(name = "distance_km", precision = 9, scale = 3)
    private BigDecimal distanceKm;

    @Column(name = "duration_seconds")
    private Integer durationSeconds;

    @Column(precision = 12, scale = 2)
    private BigDecimal fare;

    @Column(name = "cancellation_fee", precision = 12, scale = 2)
    private BigDecimal cancellationFee;

    @Column(name = "payment_status", length = 12)
    private String paymentStatus;

    @Column(name = "driver_rating_given")
    private Short driverRatingGiven;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RiderTripHistory() {
    }

    public RiderTripHistory(UUID tripId, UUID rideRequestId, UUID riderId, UUID driverId,
                             TripHistoryStatus status, String pickupAddress, String dropoffAddress) {
        this.tripId = tripId;
        this.rideRequestId = rideRequestId;
        this.riderId = riderId;
        this.driverId = driverId;
        this.status = status;
        this.pickupAddress = pickupAddress;
        this.dropoffAddress = dropoffAddress;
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

    public void applyPaymentSettled(String paymentStatus, BigDecimal amount) {
        this.paymentStatus = paymentStatus;
        this.fare = amount;
        this.updatedAt = Instant.now();
    }

    public void applyDriverRatingGiven(short score) {
        this.driverRatingGiven = score;
        this.updatedAt = Instant.now();
    }

    public UUID getTripId() {
        return tripId;
    }

    public UUID getRideRequestId() {
        return rideRequestId;
    }

    public UUID getRiderId() {
        return riderId;
    }

    public UUID getDriverId() {
        return driverId;
    }

    public TripHistoryStatus getStatus() {
        return status;
    }

    public String getPickupAddress() {
        return pickupAddress;
    }

    public String getDropoffAddress() {
        return dropoffAddress;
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

    public BigDecimal getCancellationFee() {
        return cancellationFee;
    }

    public String getPaymentStatus() {
        return paymentStatus;
    }

    public Short getDriverRatingGiven() {
        return driverRatingGiven;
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
