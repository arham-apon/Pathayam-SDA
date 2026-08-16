package com.pathayam.gateway.filter;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @Test
    void invalidUuidIsReplacedWithFreshUuid() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/riders/requests")
                        .header("X-Correlation-Id", "not-a-uuid")
                        .build());

        AtomicReference<ServerHttpRequest> downstream = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            downstream.set(ex.getRequest());
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        String value = downstream.get().getHeaders().getFirst("X-Correlation-Id");
        assertThat(value).isNotNull();
        assertThat(UUID.fromString(value)).isNotNull();
        assertThat(value).isNotEqualTo("not-a-uuid");
        assertThat((String) exchange.getAttribute(GatewayAttributes.CORRELATION_ID)).isEqualTo(value);
    }

    @Test
    void validUuidIsPreserved() {
        String valid = UUID.randomUUID().toString();
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/riders/requests")
                        .header("X-Correlation-Id", valid)
                        .build());

        AtomicReference<ServerHttpRequest> downstream = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            downstream.set(ex.getRequest());
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(downstream.get().getHeaders().getFirst("X-Correlation-Id")).isEqualTo(valid);
    }

    @Test
    void absentHeaderGeneratesUuid() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/riders/requests").build());

        AtomicReference<ServerHttpRequest> downstream = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            downstream.set(ex.getRequest());
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(UUID.fromString(downstream.get().getHeaders().getFirst("X-Correlation-Id")))
                .isNotNull();
    }

    @Test
    void hasOrderMinus150() {
        assertThat(((Ordered) filter).getOrder()).isEqualTo(-150);
    }
}
