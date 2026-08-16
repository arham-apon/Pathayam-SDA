package com.pathayam.gateway.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.Instant;

/**
 * Fallback target for circuit breakers. Returns the frozen UPSTREAM_UNAVAILABLE
 * envelope with a 503 status.
 */
@RestController
@RequestMapping("/fallback")
public class FallbackController {

    private record Envelope(
            @JsonProperty("timestamp") String timestamp,
            @JsonProperty("status") int status,
            @JsonProperty("error") String error,
            @JsonProperty("message") String message,
            @JsonProperty("path") String path,
            @JsonProperty("correlationId") String correlationId) {
    }

    @RequestMapping(value = {"/rider", "/driver", "/identity", "/notification", "/matching", "/trip", "/payment", "/generic"},
            method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE},
            produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<ResponseEntity<Envelope>> fallback() {
        String cid = MDC.get("correlationId");
        return Mono.just(ResponseEntity.status(503)
                .body(new Envelope(Instant.now().toString(), 503, "UPSTREAM_UNAVAILABLE",
                        "Service temporarily unavailable", "/fallback", cid == null ? "" : cid)));
    }
}
