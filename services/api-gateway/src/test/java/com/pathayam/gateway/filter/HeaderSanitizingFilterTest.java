package com.pathayam.gateway.filter;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class HeaderSanitizingFilterTest {

    private final HeaderSanitizingFilter filter = new HeaderSanitizingFilter();

    @Test
    void stripsAllInboundIdentityAndInternalHeaders() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/riders/requests")
                        .header("X-User-Id", "victim-uuid")
                        .header("X-User-Roles", "ADMIN")
                        .header("X-User-Email", "attacker@example.com")
                        .header("X-Correlation-Id", "attacker-correlation")
                        .header("X-Internal-Token", "super-secret")
                        .header("X-Safe-Header", "kept")
                        .build());

        AtomicReference<ServerHttpRequest> downstream = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            downstream.set(ex.getRequest());
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        ServerHttpRequest request = downstream.get();
        assertThat(request.getHeaders().getFirst("X-User-Id")).isNull();
        assertThat(request.getHeaders().getFirst("X-User-Roles")).isNull();
        assertThat(request.getHeaders().getFirst("X-User-Email")).isNull();
        assertThat(request.getHeaders().getFirst("X-Correlation-Id")).isNull();
        assertThat(request.getHeaders().getFirst("X-Internal-Token")).isNull();
        assertThat(request.getHeaders().getFirst("X-Safe-Header")).isEqualTo("kept");
    }

    @Test
    void hasOrderMinus200() {
        assertThat(((Ordered) filter).getOrder()).isEqualTo(-200);
    }
}
