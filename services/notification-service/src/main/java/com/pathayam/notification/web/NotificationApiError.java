package com.pathayam.notification.web;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record NotificationApiError(
        @JsonProperty("timestamp") String timestamp,
        @JsonProperty("status") int status,
        @JsonProperty("error") String error,
        @JsonProperty("message") String message,
        @JsonProperty("path") String path,
        @JsonProperty("correlationId") String correlationId) {

    public static NotificationApiError of(int status, String error, String message, String path,
                                          String correlationId) {
        return new NotificationApiError(Instant.now().toString(), status, error, message, path, correlationId);
    }
}
