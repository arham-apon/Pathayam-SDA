package com.pathayam.rider.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "riders")
public class Rider {

    @Id
    private UUID id;

    @Column(name = "full_name", nullable = false, length = 120)
    private String fullName;

    @Column(nullable = false, length = 20)
    private String phone;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(name = "home_address", length = 255)
    private String homeAddress;

    @Column(name = "rating_sum", nullable = false)
    private int ratingSum;

    @Column(name = "rating_count", nullable = false)
    private int ratingCount;

    @Column(name = "total_trips", nullable = false)
    private int totalTrips;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Rider() {
    }

    public Rider(UUID id, String fullName, String phone, String email, String homeAddress) {
        this.id = id;
        this.fullName = fullName;
        this.phone = phone;
        this.email = email;
        this.homeAddress = homeAddress;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void updateProfile(String fullName, String phone, String email, String homeAddress) {
        this.fullName = fullName;
        this.phone = phone;
        this.email = email;
        this.homeAddress = homeAddress;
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

    public String getHomeAddress() {
        return homeAddress;
    }

    public int getRatingSum() {
        return ratingSum;
    }

    public int getRatingCount() {
        return ratingCount;
    }

    public int getTotalTrips() {
        return totalTrips;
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
