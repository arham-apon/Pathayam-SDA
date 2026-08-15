package com.pathayam.rider.web;

public record ApiError(
        String timestamp,
        int status,
        String error,
        String message,
        String path,
        String correlationId
) {
}
