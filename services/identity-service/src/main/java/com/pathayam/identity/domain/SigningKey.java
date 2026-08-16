package com.pathayam.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "signing_keys")
public class SigningKey {

    @Id
    private String kid;

    @Column(nullable = false)
    private String publicPem;

    @Column(nullable = false)
    private String privatePem;

    @Column(nullable = false)
    private String algorithm;

    @Column(nullable = false)
    private boolean active;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant retiredAt;

    protected SigningKey() {
    }

    public SigningKey(String kid, String publicPem, String privatePem, String algorithm) {
        this.kid = kid;
        this.publicPem = publicPem;
        this.privatePem = privatePem;
        this.algorithm = algorithm;
        this.active = true;
        this.createdAt = Instant.now();
    }

    public String getKid() {
        return kid;
    }

    public String getPublicPem() {
        return publicPem;
    }

    public String getPrivatePem() {
        return privatePem;
    }

    public String getAlgorithm() {
        return algorithm;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getRetiredAt() {
        return retiredAt;
    }

    public void retire() {
        this.active = false;
        this.retiredAt = Instant.now();
    }
}
