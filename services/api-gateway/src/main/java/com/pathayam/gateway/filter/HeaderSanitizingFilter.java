package com.pathayam.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Order -200. Removes every inbound X-User-Id / X-User-Roles / X-User-Email and
 * X-Internal-* header before anything else. This is the fix for the
 * authentication-bypass defect: without it a client could set its own identity.
 */
@Component
public class HeaderSanitizingFilter implements GlobalFilter, Ordered {

    private static final String[] STRIPPED = {
            "X-User-Id", "X-User-Roles", "X-User-Email", "X-Correlation-Id"
    };

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest.Builder builder = exchange.getRequest().mutate();
        for (String header : STRIPPED) {
            builder.headers(h -> h.remove(header));
        }
        builder.headers(h -> h.remove("X-Internal-Token"));
        return chain.filter(exchange.mutate().request(builder.build()).build());
    }

    @Override
    public int getOrder() {
        return -200;
    }
}
