package com.pathayam.gateway.filter;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Order -50. In jwks mode, sets X-User-Id / X-User-Roles / X-User-Email from the
 * validated JWT claims (never from the client). In dev mode the inbound headers pass
 * through untouched (HeaderSanitizing does not strip them).
 */
@Component
public class IdentityPropagationFilter implements GlobalFilter, Ordered {

    private final String securityMode;

    public IdentityPropagationFilter(@Value("${pathayam.security.mode:jwks}") String securityMode) {
        this.securityMode = securityMode;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if ("dev".equals(securityMode)) {
            return chain.filter(exchange);
        }
        String userId = exchange.getAttribute(GatewayAttributes.USER_ID);
        List<String> roles = exchange.getAttribute(GatewayAttributes.USER_ROLES);
        String email = exchange.getAttribute(GatewayAttributes.USER_EMAIL);
        String correlationId = exchange.getAttribute(GatewayAttributes.CORRELATION_ID);

        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(h -> {
                    h.set("X-User-Id", userId != null ? userId : "");
                    h.set("X-User-Roles", roles != null ? String.join(",", roles) : "");
                    h.set("X-User-Email", email != null ? email : "");
                    h.set("X-Correlation-Id", correlationId != null ? correlationId : "");
                })
                .build();
        return chain.filter(exchange.mutate().request(request).build());
    }

    @Override
    public int getOrder() {
        return -50;
    }
}
