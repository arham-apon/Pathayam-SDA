package com.pathayam.identity.domain;

import com.pathayam.identity.security.LockoutPolicy;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String emailNormalized;

    @Column(nullable = false)
    private String passwordHash;

    @Column(nullable = false)
    private String fullName;

    @Column(nullable = false)
    private String phone;

    @Column(nullable = false)
    private String status;

    @Column(nullable = false)
    private int failedAttempts;

    private Instant lockedUntil;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected User() {
    }

    public User(UUID id, String email, String emailNormalized, String passwordHash,
                String fullName, String phone) {
        this.id = id;
        this.email = email;
        this.emailNormalized = emailNormalized;
        this.passwordHash = passwordHash;
        this.fullName = fullName;
        this.phone = phone;
        this.status = "ACTIVE";
        this.failedAttempts = 0;
        this.lockedUntil = null;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getEmailNormalized() {
        return emailNormalized;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getFullName() {
        return fullName;
    }

    public String getPhone() {
        return phone;
    }

    public String getStatus() {
        return status;
    }

    public int getFailedAttempts() {
        return failedAttempts;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public long getVersion() {
        return version;
    }

    public boolean isLocked() {
        return LockoutPolicy.isLocked(lockedUntil);
    }

    public void recordFailedAttempt() {
        failedAttempts++;
        if (LockoutPolicy.shouldLock(failedAttempts)) {
            this.status = "LOCKED";
            this.lockedUntil = LockoutPolicy.lockUntil();
        }
        touched();
    }

    public void resetFailedAttempts() {
        this.failedAttempts = 0;
        this.status = "ACTIVE";
        this.lockedUntil = null;
        touched();
    }

    public void updateProfile(String fullName, String phone) {
        if (fullName != null) {
            this.fullName = fullName;
        }
        if (phone != null) {
            this.phone = phone;
        }
        touched();
    }

    public void changePassword(String newHash) {
        this.passwordHash = newHash;
        touched();
    }

    private void touched() {
        this.updatedAt = Instant.now();
    }
}
