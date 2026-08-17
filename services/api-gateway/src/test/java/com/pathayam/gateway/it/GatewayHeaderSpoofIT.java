package com.pathayam.gateway.it;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

/**
 * A25: a client spoofing X-User-Id / X-User-Roles headers cannot impersonate
 * another user — the sanitizing filter strips them and the identity filters
 * re-stamp the values from the validated token.
 */
class GatewayHeaderSpoofIT extends GatewayRedisITBase {

    private static final String RIDER_USER = UUID.randomUUID().toString();

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
        GatewayTestInfra.WIREMOCK.stubFor(get(urlEqualTo("/riders/requests")).willReturn(ok("{\"ok\":true}")));
    }

    @Test
    void a25SpoofedUserIdAndRolesAreStrippedAndReplacedWithTokenIdentity() {
        String attackerId = UUID.randomUUID().toString();
        client.get().uri("/riders/requests")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(RIDER_USER, List.of("RIDER")))
                .header("X-User-Id", attackerId)
                .header("X-User-Roles", "ADMIN")
                .header("X-User-Email", "admin@evil.example.com")
                .exchange()
                .expectStatus().isOk();

        GatewayTestInfra.WIREMOCK.verify(getRequestedFor(urlEqualTo("/riders/requests"))
                .withHeader("X-User-Id", equalTo(RIDER_USER))
                .withHeader("X-User-Roles", equalTo("RIDER"))
                .withHeader("X-User-Email", equalTo("rider@example.com")));
    }
}