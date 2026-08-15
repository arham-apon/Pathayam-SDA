package com.pathayam.driver.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "driver_documents")
public class DriverDocument {

    @Id
    private UUID id;

    @Column(name = "driver_id", nullable = false)
    private UUID driverId;

    @Enumerated(EnumType.STRING)
    @Column(name = "doc_type", nullable = false, length = 30)
    private DocType docType;

    @Column(nullable = false, length = 120)
    private String reference;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private DocStatus status = DocStatus.PENDING;

    @Column(name = "expires_on")
    private LocalDate expiresOn;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    protected DriverDocument() {
    }

    public DriverDocument(UUID id, UUID driverId, DocType docType, String reference, LocalDate expiresOn) {
        this.id = id;
        this.driverId = driverId;
        this.docType = docType;
        this.reference = reference;
        this.expiresOn = expiresOn;
        this.uploadedAt = Instant.now();
    }

    public void update(String reference, LocalDate expiresOn) {
        this.reference = reference;
        this.expiresOn = expiresOn;
        this.status = DocStatus.PENDING;
        this.uploadedAt = Instant.now();
        this.reviewedAt = null;
    }

    public UUID getId() {
        return id;
    }

    public UUID getDriverId() {
        return driverId;
    }

    public DocType getDocType() {
        return docType;
    }

    public String getReference() {
        return reference;
    }

    public DocStatus getStatus() {
        return status;
    }

    public LocalDate getExpiresOn() {
        return expiresOn;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }
}
