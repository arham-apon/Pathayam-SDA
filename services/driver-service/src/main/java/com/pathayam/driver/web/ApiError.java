package com.pathayam.driver.web;

public record ApiError(
        String timestamp,
        int status,
        String error,
        String message,
        String path,
        String correlationId
) {
}
