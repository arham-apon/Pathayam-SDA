package com.pathayam.gateway.filter;

import org.slf4j.MDC;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Order -150. Reads X-Correlation-Id; if absent or not a valid UUID, generates one.
 * Puts it in the MDC and as an exchange attribute so the identity filter can echo it.
 */
@Component
public class CorrelationIdFilter implements GlobalFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String inbound = exchange.getRequest().getHeaders().getFirst("X-Correlation-Id");
        String correlationId = (inbound != null && isUuid(inbound)) ? inbound : UUID.randomUUID().toString();
        exchange.getAttributes().put(GatewayAttributes.CORRELATION_ID, correlationId);
        MDC.put("correlationId", correlationId);
        exchange.getResponse().getHeaders().set("X-Correlation-Id", correlationId);
        ServerHttpRequest request = exchange.getRequest().mutate()
                .header("X-Correlation-Id", correlationId)
                .build();
        return chain.filter(exchange.mutate().request(request).build())
                .doFinally(signal -> MDC.remove("correlationId"));
    }

    private static boolean isUuid(String value) {
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public int getOrder() {
        return -150;
    }
}
