package com.pathayam.gateway.it;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * A36: a WebSocket upgrade to /ws/driver-location must be proxied (101), not
 * answered with 404.
 */
class GatewayWsIT extends GatewayRedisITBase {

    private static final String DRIVER_USER = UUID.randomUUID().toString();

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
    }

    @Test
    void a36WebSocketUpgradeIsProxiedAndEchoes() {
        assertThatCode(() -> HttpClient.create()
                .port(port)
                .headers(h -> h.set(HttpHeaders.AUTHORIZATION,
                        "Bearer " + GatewayTestInfra.tokenFor(DRIVER_USER, List.of("DRIVER"))))
                .websocket()
                .uri("/ws/driver-location")
                .handle((in, out) -> out.sendString(reactor.core.publisher.Mono.just("ping"))
                        .then(in.receive().asString().take(1).then()))
                .blockLast(Duration.ofSeconds(10))).doesNotThrowAnyException();
    }
}