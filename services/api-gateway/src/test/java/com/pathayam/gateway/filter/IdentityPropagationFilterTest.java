package com.pathayam.gateway.filter;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class IdentityPropagationFilterTest {

    @Test
    void jwksModeSetsUserHeadersFromAttributes() {
        IdentityPropagationFilter filter = new IdentityPropagationFilter("jwks");
        String userId = UUID.randomUUID().toString();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/riders/requests").build());
        exchange.getAttributes().put(GatewayAttributes.USER_ID, userId);
        exchange.getAttributes().put(GatewayAttributes.USER_ROLES, List.of("RIDER", "DRIVER"));
        exchange.getAttributes().put(GatewayAttributes.USER_EMAIL, "rider@example.com");
        exchange.getAttributes().put(GatewayAttributes.CORRELATION_ID, "corr-123");

        AtomicReference<ServerHttpRequest> downstream = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            downstream.set(ex.getRequest());
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        ServerHttpRequest request = downstream.get();
        assertThat(request.getHeaders().getFirst("X-User-Id")).isEqualTo(userId);
        assertThat(request.getHeaders().getFirst("X-User-Roles")).isEqualTo("RIDER,DRIVER");
        assertThat(request.getHeaders().getFirst("X-User-Email")).isEqualTo("rider@example.com");
        assertThat(request.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-123");
    }

    @Test
    void devModePassesHeadersThroughUntouched() {
        IdentityPropagationFilter filter = new IdentityPropagationFilter("dev");
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/riders/requests")
                        .header("X-User-Id", "inbound")
                        .header("X-User-Roles", "RIDER")
                        .header("X-User-Email", "in@example.com")
                        .build());

        AtomicReference<ServerHttpRequest> downstream = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            downstream.set(ex.getRequest());
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(downstream.get().getHeaders().getFirst("X-User-Id")).isEqualTo("inbound");
        assertThat(downstream.get().getHeaders().getFirst("X-User-Roles")).isEqualTo("RIDER");
        assertThat(downstream.get().getHeaders().getFirst("X-User-Email")).isEqualTo("in@example.com");
    }
}
