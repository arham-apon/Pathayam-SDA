package com.pathayam.gateway.it;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * A37: when the Identity service is unreachable a request to /auth/login must
 * return the 503 UPSTREAM_UNAVAILABLE envelope, not a 500 stack trace.
 */
class GatewayIdentityDownIT extends GatewayRedisITBase {

    private static final String USER = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void identityDown(DynamicPropertyRegistry registry) {
        registry.add("IDENTITY_URI", () -> "http://localhost:19999");
    }

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
        GatewayTestInfra.WIREMOCK.stubFor(get(urlEqualTo("/drivers/1")).willReturn(ok("{\"driver\":true}")));
    }

    @Test
    void a37IdentityDownReturns503EnvelopeNot500() {
        client.post().uri("/auth/login")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .bodyValue("{\"email\":\"rider@example.com\",\"password\":\"secret\"}")
                .exchange()
                .expectStatus().isEqualTo(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
                .expectBody().jsonPath("$.error").isEqualTo("UPSTREAM_UNAVAILABLE");
    }

    @Test
    void a37OtherRoutesStillWorkWhenIdentityIsDown() {
        assertThatCode(() -> client.get().uri("/drivers/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(USER, List.of("DRIVER")))
                .exchange()
                .expectStatus().isOk()).doesNotThrowAnyException();
    }
}