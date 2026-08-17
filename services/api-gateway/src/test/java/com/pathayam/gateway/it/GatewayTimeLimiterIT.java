package com.pathayam.gateway.it;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A31: a downstream response taking 10 s trips the 5 s time-limiter, so the
 * gateway returns a 503 well before the downstream completes.
 */
class GatewayTimeLimiterIT extends GatewayRedisITBase {

    private static final String DRIVER_USER = UUID.randomUUID().toString();

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
        GatewayTestInfra.WIREMOCK.stubFor(get(urlEqualTo("/drivers/slow"))
                .willReturn(aResponse().withFixedDelay(10_000).withStatus(200)));
    }

    @Test
    void a31SlowDownstreamTripsTimeLimiterAtFiveSeconds() {
        Instant start = Instant.now();
        client.get().uri("/drivers/slow")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(DRIVER_USER, List.of("DRIVER")))
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        long elapsed = Duration.between(start, Instant.now()).toMillis();

        assertThat(elapsed).isGreaterThanOrEqualTo(4_000).isLessThan(9_000);
    }
}