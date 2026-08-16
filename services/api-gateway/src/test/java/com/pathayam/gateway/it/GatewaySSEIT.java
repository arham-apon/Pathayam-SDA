package com.pathayam.gateway.it;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A39: an SSE response from the assistant stream must deliver chunks
 * progressively, not buffered until the whole stream is ready.
 */
class GatewaySSEIT extends GatewayRedisITBase {

    private static final String USER = UUID.randomUUID().toString();

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
    }

    @Test
    void a39SseChunksArriveProgressively() {
        Instant start = Instant.now();
        List<String> chunks = client.get().uri("/assistant/chat/stream")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(USER, List.of("RIDER")))
                .exchange()
                .expectStatus().isOk()
                .returnResult(String.class).getResponseBody()
                .collectList().block(Duration.ofSeconds(20));

        assertThat(chunks).containsExactly("chunk-0", "chunk-1", "chunk-2", "chunk-3");
        long elapsed = Duration.between(start, Instant.now()).toMillis();
        assertThat(elapsed).isGreaterThanOrEqualTo(700);
    }
}