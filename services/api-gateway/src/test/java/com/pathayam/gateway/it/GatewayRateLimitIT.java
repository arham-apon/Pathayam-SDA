package com.pathayam.gateway.it;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.FluxExchangeResult;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A32/A33: the rate limiter denies once a user's burst is spent and every 429
 * carries a Retry-After header.
 */
class GatewayRateLimitIT extends GatewayRedisITBase {

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
        GatewayTestInfra.WIREMOCK.stubFor(get(urlEqualTo("/riders/requests")).willReturn(ok("{\"ok\":true}")));
        GatewayTestInfra.WIREMOCK.stubFor(post(urlEqualTo("/auth/login")).willReturn(ok("{\"ok\":true}")));
    }

    @Test
    void a32HundredRapidRequestsFromOneUserExhaustBurstThenGet429WithRetryAfter() {
        String user = UUID.randomUUID().toString();
        List<FluxExchangeResult<String>> responses = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            responses.add(client.get().uri("/riders/requests")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(user, List.of("RIDER")))
                    .exchange()
                    .returnResult(String.class));
        }

        long ok = responses.stream().filter(r -> r.getStatus().value() == HttpStatus.OK.value()).count();
        long tooMany = responses.stream().filter(r -> r.getStatus().value() == HttpStatus.TOO_MANY_REQUESTS.value()).count();

        assertThat(ok).isGreaterThan(0);
        assertThat(tooMany).isGreaterThanOrEqualTo(10);
        responses.stream()
                .filter(r -> r.getStatus().value() == HttpStatus.TOO_MANY_REQUESTS.value())
                .forEach(r -> assertThat(r.getResponseHeaders().getFirst("Retry-After")).isEqualTo("1"));
    }

    @Test
    void a33TwentyLoginsPerMinuteFromOneIpHitAuthLimiter() {
        List<FluxExchangeResult<String>> responses = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            responses.add(client.post().uri("/auth/login")
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .bodyValue("{\"email\":\"x@y.z\",\"password\":\"secret\"}")
                    .exchange()
                    .returnResult(String.class));
        }

        long ok = responses.stream().filter(r -> r.getStatus().value() == HttpStatus.OK.value()).count();
        long tooMany = responses.stream().filter(r -> r.getStatus().value() == HttpStatus.TOO_MANY_REQUESTS.value()).count();

        assertThat(ok).isGreaterThan(0);
        assertThat(tooMany).isGreaterThanOrEqualTo(10);
        responses.stream()
                .filter(r -> r.getStatus().value() == HttpStatus.TOO_MANY_REQUESTS.value())
                .forEach(r -> assertThat(r.getResponseHeaders().getFirst("Retry-After")).isEqualTo("1"));
    }
}