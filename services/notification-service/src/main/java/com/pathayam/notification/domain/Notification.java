package com.pathayam.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    private UUID id;

    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    private String channel;

    @Column(nullable = false)
    private String template;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String body;

    @Column(nullable = false, columnDefinition = "jsonb")
    @JdbcTypeCode(SqlTypes.JSON)
    private String data;

    @Column(nullable = false)
    private String status;

    private Instant readAt;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant sentAt;

    @Column(nullable = false)
    private int attempts;

    private String lastError;

    protected Notification() {
    }

    public Notification(UUID id, UUID userId, String channel, String template,
                        String title, String body, String data) {
        this.id = id;
        this.userId = userId;
        this.channel = channel;
        this.template = template;
        this.title = title;
        this.body = body;
        this.data = data == null ? "{}" : data;
        this.status = "PENDING";
        this.createdAt = Instant.now();
        this.attempts = 0;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getChannel() {
        return channel;
    }

    public String getTemplate() {
        return template;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public String getData() {
        return data;
    }

    public String getStatus() {
        return status;
    }

    public Instant getReadAt() {
        return readAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public int getAttempts() {
        return attempts;
    }

    public String getLastError() {
        return lastError;
    }

    public void markSent() {
        this.status = "SENT";
        this.sentAt = Instant.now();
        this.attempts++;
    }

    public void markFailed(String error) {
        this.status = "FAILED";
        this.lastError = error;
        this.attempts++;
    }

    public void markRead() {
        if (this.readAt == null) {
            this.readAt = Instant.now();
        }
    }
}
