package com.pathayam.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification_log")
public class NotificationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private UUID notificationId;

    @Column(nullable = false)
    private String eventType;

    private String detail;

    @Column(nullable = false)
    private Instant loggedAt;

    protected NotificationLog() {
    }

    public NotificationLog(UUID notificationId, String eventType, String detail) {
        this.notificationId = notificationId;
        this.eventType = eventType;
        this.detail = detail;
        this.loggedAt = Instant.now();
    }
}
