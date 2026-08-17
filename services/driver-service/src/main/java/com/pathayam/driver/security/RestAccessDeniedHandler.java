package com.pathayam.driver.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.driver.util.TimeUtil;
import com.pathayam.driver.web.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
public class RestAccessDeniedHandler implements AccessDeniedHandler {

    private final ObjectMapper objectMapper;

    public RestAccessDeniedHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException accessDeniedException)
            throws java.io.IOException {
        String correlationId = request.getHeader("X-Correlation-Id");
        ApiError body = new ApiError(
                TimeUtil.format(Instant.now()),
                HttpStatus.FORBIDDEN.value(),
                "FORBIDDEN",
                "You do not have access to this resource",
                request.getRequestURI(),
                safeUuid(correlationId)
        );
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), body);
    }

    private String safeUuid(String value) {
        try {
            return value != null ? UUID.fromString(value).toString() : UUID.randomUUID().toString();
        } catch (IllegalArgumentException e) {
            return UUID.randomUUID().toString();
        }
    }
}
