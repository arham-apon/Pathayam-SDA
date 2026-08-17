package com.pathayam.gateway.it;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Covers the identity/authorization edge cases A25-A29 and the CORS edge cases
 * A34-A35 against a real gateway with a WireMock backend.
 */
class GatewayFlowIT extends GatewayRedisITBase {

    private static final String RIDER_USER = UUID.randomUUID().toString();
    private static final String DRIVER_USER = UUID.randomUUID().toString();

    @BeforeAll
    static void stubBackend() {
        GatewayTestInfra.WIREMOCK.stubFor(get(urlEqualTo("/riders/requests"))
                .willReturn(ok("{\"ok\":true}")));
        GatewayTestInfra.WIREMOCK.stubFor(get(urlEqualTo("/drivers/1"))
                .willReturn(ok("{\"driver\":true}")));
    }

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
        stubBackend();
    }

    @Test
    void a25InjectedUserIdIsStrippedAndReplacedByTokenSub() {
        String attackerId = UUID.randomUUID().toString();
        client.get().uri("/riders/requests")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(RIDER_USER, List.of("RIDER")))
                .header("X-User-Id", attackerId)
                .header("X-User-Roles", "ADMIN")
                .exchange()
                .expectStatus().isOk();
        GatewayTestInfra.WIREMOCK.verify(
                com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(urlEqualTo("/riders/requests"))
                        .withHeader("X-User-Id", com.github.tomakehurst.wiremock.client.WireMock.equalTo(RIDER_USER)));
    }

    @Test
    void a26UserIdWithoutTokenOnProtectedRouteReturns401() {
        client.get().uri("/drivers/1")
                .header("X-User-Id", UUID.randomUUID().toString())
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void a27InvalidCorrelationIdIsReplacedOnResponse() {
        String fresh = client.get().uri("/riders/requests")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(RIDER_USER, List.of("RIDER")))
                .header("X-Correlation-Id", "not-a-uuid")
                .exchange()
                .expectStatus().isOk()
                .returnResult(String.class).getResponseHeaders().getFirst("X-Correlation-Id");
        assertThat(fresh).isNotNull();
        assertThat(UUID.fromString(fresh)).isNotNull();
        assertThat(fresh).isNotEqualTo("not-a-uuid");
    }

    @Test
    void a28RiderTokenOnDriverRouteReturns403() {
        client.get().uri("/drivers/1")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(RIDER_USER, List.of("RIDER")))
                .exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void a29DualRoleTokenOnDriverRouteAllowed() {
        client.get().uri("/drivers/1")
                .header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + GatewayTestInfra.tokenFor(DRIVER_USER, List.of("RIDER", "DRIVER")))
                .exchange()
                .expectStatus().isOk();
    }

    @Test
    void a34OptionsPreflightFromAllowedOriginReturns200WithCorsAndNoAuth() {
        client.options().uri("/riders/requests")
                .header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "GET")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000");
    }

    @Test
    void a35UnlistedOriginGetsNoAllowOriginHeader() {
        client.get().uri("/riders/requests")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(RIDER_USER, List.of("RIDER")))
                .header("Origin", "http://evil.example.com")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }
}