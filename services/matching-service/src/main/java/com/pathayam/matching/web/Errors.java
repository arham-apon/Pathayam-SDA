package com.pathayam.matching.web;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

public class Errors {

    public static class ApiException extends RuntimeException {

        public final HttpStatus status;

        public ApiException(HttpStatus s, String m) {
            super(m);
            status = s;
        }
    }

    @RestControllerAdvice
    static class Handler {

        @ExceptionHandler(ApiException.class)
        ResponseEntity<?> h(ApiException e, HttpServletRequest r) {
            return ResponseEntity.status(e.status).body(Map.of(
                    "timestamp", Instant.now().toString(),
                    "status", e.status.value(),
                    "error", e.status.name(),
                    "message", e.getMessage(),
                    "path", r.getRequestURI(),
                    "correlationId", UUID.randomUUID().toString()));
        }

        @ExceptionHandler(Exception.class)
        ResponseEntity<?> x(Exception e, HttpServletRequest r) {
            return ResponseEntity.status(500).body(Map.of(
                    "timestamp", Instant.now().toString(),
                    "status", 500,
                    "error", "INTERNAL_ERROR",
                    "message", e.getMessage(),
                    "path", r.getRequestURI(),
                    "correlationId", UUID.randomUUID().toString()));
        }
    }
}
