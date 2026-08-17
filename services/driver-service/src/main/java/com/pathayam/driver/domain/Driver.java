package com.pathayam.driver.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "drivers")
public class Driver {

    @Id
    private UUID id;

    @Column(name = "full_name", nullable = false, length = 120)
    private String fullName;

    @Column(nullable = false, length = 20)
    private String phone;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "license_number", nullable = false, length = 40)
    private String licenseNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status", nullable = false, length = 12)
    private VerificationStatus verificationStatus = VerificationStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Availability availability = Availability.OFFLINE;

    @Column(name = "active_trip_id")
    private UUID activeTripId;

    @Column(name = "rating_sum", nullable = false)
    private int ratingSum;

    @Column(name = "rating_count", nullable = false)
    private int ratingCount;

    @Column(name = "offers_received", nullable = false)
    private int offersReceived;

    @Column(name = "offers_accepted", nullable = false)
    private int offersAccepted;

    @Column(name = "total_trips", nullable = false)
    private int totalTrips;

    @Column(name = "lifetime_earnings", nullable = false, precision = 14, scale = 2)
    private BigDecimal lifetimeEarnings = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Driver() {
    }

    public Driver(UUID id, String fullName, String phone, String email, String licenseNumber) {
        this.id = id;
        this.fullName = fullName;
        this.phone = phone;
        this.email = email;
        this.licenseNumber = licenseNumber;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void updateProfile(String fullName, String phone, String email, String licenseNumber) {
        this.fullName = fullName;
        this.phone = phone;
        this.email = email;
        this.licenseNumber = licenseNumber;
        this.updatedAt = Instant.now();
    }

    public void verify(VerificationStatus status) {
        this.verificationStatus = status;
        this.updatedAt = Instant.now();
    }

    public void goAvailable() {
        this.availability = Availability.AVAILABLE;
        this.updatedAt = Instant.now();
    }

    public void goOffline() {
        this.availability = Availability.OFFLINE;
        this.updatedAt = Instant.now();
    }

    /** Event-driven only: fired by the ride.matched consumer, never by an HTTP request. */
    public void assignTrip(UUID tripId) {
        this.availability = Availability.BUSY;
        this.activeTripId = tripId;
        this.offersReceived += 1;
        this.offersAccepted += 1;
        this.updatedAt = Instant.now();
    }

    /** Event-driven only: fired by the trip.status.changed consumer on a terminal status. */
    public void freeFromTrip() {
        this.availability = Availability.AVAILABLE;
        this.activeTripId = null;
        this.updatedAt = Instant.now();
    }

    public void addRating(int score) {
        this.ratingSum += score;
        this.ratingCount += 1;
        this.updatedAt = Instant.now();
    }

    public void incrementTotalTrips() {
        this.totalTrips += 1;
        this.updatedAt = Instant.now();
    }

    public void creditEarnings(BigDecimal amount) {
        this.lifetimeEarnings = this.lifetimeEarnings.add(amount).setScale(2, RoundingMode.HALF_UP);
        this.updatedAt = Instant.now();
    }

    /** Never lets lifetime_earnings go negative, even if a refund exceeds what was tracked (edge case B50). */
    public void debitEarnings(BigDecimal amount) {
        BigDecimal result = this.lifetimeEarnings.subtract(amount);
        this.lifetimeEarnings = (result.signum() < 0 ? BigDecimal.ZERO : result).setScale(2, RoundingMode.HALF_UP);
        this.updatedAt = Instant.now();
    }

    public boolean isVerified() {
        return verificationStatus == VerificationStatus.VERIFIED;
    }

    public UUID getId() {
        return id;
    }

    public String getFullName() {
        return fullName;
    }

    public String getPhone() {
        return phone;
    }

    public String getEmail() {
        return email;
    }

    public String getLicenseNumber() {
        return licenseNumber;
    }

    public VerificationStatus getVerificationStatus() {
        return verificationStatus;
    }

    public Availability getAvailability() {
        return availability;
    }

    public UUID getActiveTripId() {
        return activeTripId;
    }

    public int getRatingSum() {
        return ratingSum;
    }

    public int getRatingCount() {
        return ratingCount;
    }

    public int getOffersReceived() {
        return offersReceived;
    }

    public int getOffersAccepted() {
        return offersAccepted;
    }

    public int getTotalTrips() {
        return totalTrips;
    }

    public BigDecimal getLifetimeEarnings() {
        return lifetimeEarnings;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }
}
