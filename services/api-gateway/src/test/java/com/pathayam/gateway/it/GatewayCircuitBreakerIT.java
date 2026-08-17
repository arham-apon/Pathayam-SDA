package com.pathayam.gateway.it;

import com.github.tomakehurst.wiremock.stubbing.StubMapping;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A30: a downstream service returning 500 twenty times opens the circuit;
 * further calls get a 503 UPSTREAM_UNAVAILABLE envelope without hitting the
 * downstream service again.
 */
class GatewayCircuitBreakerIT extends GatewayRedisITBase {

    private static final String DRIVER_USER = UUID.randomUUID().toString();

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
        GatewayTestInfra.WIREMOCK.stubFor(get(urlEqualTo("/drivers/1"))
                .willReturn(aResponse().withStatus(500)));
    }

    @Test
    void a30CircuitOpensAfterTwentyFailuresAndShortCircuits() {
        for (int i = 0; i < 20; i++) {
            client.get().uri("/drivers/1")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(DRIVER_USER, List.of("DRIVER")))
                    .exchange()
                    .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                    .expectBody().jsonPath("$.error").isEqualTo("UPSTREAM_UNAVAILABLE");
        }

        int servedAfterFailures = GatewayTestInfra.WIREMOCK.countRequestsMatching(
                getRequestedFor(urlEqualTo("/drivers/1")).build()).getCount();
        assertThat(servedAfterFailures).isEqualTo(20);

        client.get().uri("/drivers/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(DRIVER_USER, List.of("DRIVER")))
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectBody().jsonPath("$.error").isEqualTo("UPSTREAM_UNAVAILABLE");

        int servedAfterTrip = GatewayTestInfra.WIREMOCK.countRequestsMatching(
                getRequestedFor(urlEqualTo("/drivers/1")).build()).getCount();
        assertThat(servedAfterTrip).isEqualTo(20);
    }
}