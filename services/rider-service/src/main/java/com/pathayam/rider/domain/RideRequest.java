package com.pathayam.rider.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ride_requests")
public class RideRequest {

    @Id
    private UUID id;

    @Column(name = "rider_id", nullable = false)
    private UUID riderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private RideRequestStatus status;

    @Column(name = "pickup_latitude", nullable = false)
    private double pickupLatitude;

    @Column(name = "pickup_longitude", nullable = false)
    private double pickupLongitude;

    @Column(name = "pickup_address", nullable = false, length = 255)
    private String pickupAddress;

    @Column(name = "dropoff_latitude", nullable = false)
    private double dropoffLatitude;

    @Column(name = "dropoff_longitude", nullable = false)
    private double dropoffLongitude;

    @Column(name = "dropoff_address", nullable = false, length = 255)
    private String dropoffAddress;

    @Enumerated(EnumType.STRING)
    @Column(name = "vehicle_type", nullable = false, length = 20)
    private VehicleType vehicleType;

    @Column(name = "estimated_distance_km", nullable = false, precision = 9, scale = 3)
    private BigDecimal estimatedDistanceKm;

    @Column(name = "estimated_fare", nullable = false, precision = 12, scale = 2)
    private BigDecimal estimatedFare;

    @Column(name = "matched_trip_id")
    private UUID matchedTripId;

    @Column(name = "matched_driver_id")
    private UUID matchedDriverId;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancel_reason", length = 40)
    private CancelReason cancelReason;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Version
    private long version;

    protected RideRequest() {
    }

    public RideRequest(UUID id, UUID riderId, double pickupLatitude, double pickupLongitude, String pickupAddress,
                        double dropoffLatitude, double dropoffLongitude, String dropoffAddress,
                        VehicleType vehicleType, BigDecimal estimatedDistanceKm, BigDecimal estimatedFare) {
        this.id = id;
        this.riderId = riderId;
        this.status = RideRequestStatus.PENDING;
        this.pickupLatitude = pickupLatitude;
        this.pickupLongitude = pickupLongitude;
        this.pickupAddress = pickupAddress;
        this.dropoffLatitude = dropoffLatitude;
        this.dropoffLongitude = dropoffLongitude;
        this.dropoffAddress = dropoffAddress;
        this.vehicleType = vehicleType;
        this.estimatedDistanceKm = estimatedDistanceKm;
        this.estimatedFare = estimatedFare;
        this.requestedAt = Instant.now();
    }

    public void markMatched(UUID tripId, UUID driverId) {
        this.status = RideRequestStatus.MATCHED;
        this.matchedTripId = tripId;
        this.matchedDriverId = driverId;
        this.resolvedAt = Instant.now();
    }

    public void markNoDriverFound() {
        this.status = RideRequestStatus.NO_DRIVER_FOUND;
        this.resolvedAt = Instant.now();
    }

    public void markCancelled(CancelReason reason) {
        this.status = RideRequestStatus.CANCELLED;
        this.cancelReason = reason;
        this.resolvedAt = Instant.now();
    }

    public boolean isPending() {
        return this.status == RideRequestStatus.PENDING;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRiderId() {
        return riderId;
    }

    public RideRequestStatus getStatus() {
        return status;
    }

    public double getPickupLatitude() {
        return pickupLatitude;
    }

    public double getPickupLongitude() {
        return pickupLongitude;
    }

    public String getPickupAddress() {
        return pickupAddress;
    }

    public double getDropoffLatitude() {
        return dropoffLatitude;
    }

    public double getDropoffLongitude() {
        return dropoffLongitude;
    }

    public String getDropoffAddress() {
        return dropoffAddress;
    }

    public VehicleType getVehicleType() {
        return vehicleType;
    }

    public BigDecimal getEstimatedDistanceKm() {
        return estimatedDistanceKm;
    }

    public BigDecimal getEstimatedFare() {
        return estimatedFare;
    }

    public UUID getMatchedTripId() {
        return matchedTripId;
    }

    public UUID getMatchedDriverId() {
        return matchedDriverId;
    }

    public CancelReason getCancelReason() {
        return cancelReason;
    }

    public Instant getRequestedAt() {
        return requestedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public long getVersion() {
        return version;
    }
}
