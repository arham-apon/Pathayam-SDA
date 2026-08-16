package com.pathayam.gateway.filter;

import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Per-route role guard referenced as RequireRole=RIDER,DRIVER. Returns 403 unless
 * the validated token (placed in exchange attributes by JwtAuthenticationFilter)
 * carries at least one of the required roles. Public paths and dev mode are already
 * handled upstream.
 */
@Component
public class RequireRoleGatewayFilterFactory extends AbstractGatewayFilterFactory<RequireRoleGatewayFilterFactory.Config> {

    public RequireRoleGatewayFilterFactory() {
        super(Config.class);
    }

    @Override
    public List<String> shortcutFieldOrder() {
        return List.of("roles");
    }

    @Override
    public GatewayFilter apply(Config config) {
        Set<String> required = new HashSet<>(config.getRoles());
        return (exchange, chain) -> {
            if (Boolean.TRUE.equals(exchange.getAttribute(GatewayAttributes.PUBLIC_PATH))) {
                return chain.filter(exchange);
            }
            List<String> granted = exchange.getAttribute(GatewayAttributes.USER_ROLES);
            if (granted == null || granted.isEmpty()) {
                return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden"));
            }
            Set<String> grantedSet = new HashSet<>(granted);
            boolean ok = required.stream().anyMatch(grantedSet::contains);
            if (!ok) {
                return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden"));
            }
            return chain.filter(exchange);
        };
    }

    public static class Config {
        private List<String> roles;

        public List<String> getRoles() {
            return roles;
        }

        public void setRoles(List<String> roles) {
            this.roles = roles;
        }
    }
}
