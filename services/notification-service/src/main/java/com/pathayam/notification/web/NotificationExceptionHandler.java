package com.pathayam.notification.web;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@RestControllerAdvice
public class NotificationExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(NotificationExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<NotificationApiError> handleValidation(MethodArgumentNotValidException ex,
                                                                 HttpServletRequest request) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(f -> f.getDefaultMessage())
                .orElse("validation failed");
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", msg, request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<NotificationApiError> handleIllegalArgument(IllegalArgumentException ex,
                                                                      HttpServletRequest request) {
        return build(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", ex.getMessage(), request);
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<NotificationApiError> handleUnauthenticated(BadCredentialsException ex,
                                                                      HttpServletRequest request) {
        return build(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Unauthenticated", request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<NotificationApiError> handleForbidden(AccessDeniedException ex,
                                                                HttpServletRequest request) {
        return build(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied", request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<NotificationApiError> handleConflict(DataIntegrityViolationException ex,
                                                               HttpServletRequest request) {
        return build(HttpStatus.CONFLICT, "CONFLICT", "Resource conflict", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<NotificationApiError> handleGeneric(Exception ex, HttpServletRequest request) {
        log.error("unhandled exception on {} ({})", request.getRequestURI(), correlationId(), ex);
        return build(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "An unexpected error occurred", request);
    }

    private ResponseEntity<NotificationApiError> build(HttpStatus status, String code, String message,
                                                       HttpServletRequest request) {
        NotificationApiError error = NotificationApiError.of(status.value(), code, message,
                request.getRequestURI(), correlationId());
        return ResponseEntity.status(status).body(error);
    }

    private String correlationId() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes sra) {
            String cid = sra.getRequest().getHeader("X-Correlation-Id");
            if (cid != null) {
                return cid;
            }
        }
        return "";
    }
}
