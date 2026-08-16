package com.pathayam.gateway.filter;

import com.pathayam.gateway.config.JwtDecoderConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;

/**
 * Order -100. Validates the Authorization: Bearer JWT against the JWKS URI and
 * checks iss / aud / tokenType. Skips public paths. In dev mode JWT validation is
 * skipped (identity is read from headers).
 */
@Component
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {

    private final ReactiveJwtDecoder jwtDecoder;
    private final String securityMode;
    private final String jwksUri;

    public JwtAuthenticationFilter(ReactiveJwtDecoder jwtDecoder,
                                   @Value("${pathayam.security.mode:jwks}") String securityMode,
                                   @Value("${pathayam.security.jwks-uri:http://localhost:8081/auth/.well-known/jwks.json}") String jwksUri) {
        this.jwtDecoder = jwtDecoder;
        this.securityMode = securityMode;
        this.jwksUri = jwksUri;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (isPublicPath(path)) {
            exchange.getAttributes().put(GatewayAttributes.PUBLIC_PATH, true);
            return chain.filter(exchange);
        }
        if ("dev".equals(securityMode)) {
            return chain.filter(exchange);
        }

        String header = exchange.getRequest().getHeaders().getFirst("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing bearer token"));
        }
        String token = header.substring(7);
        return jwtDecoder.decode(token)
                .flatMap(jwt -> validateClaims(jwt).thenReturn(jwt))
                .flatMap(jwt -> {
                    exchange.getAttributes().put(GatewayAttributes.USER_ID, jwt.getSubject());
                    exchange.getAttributes().put(GatewayAttributes.USER_ROLES, rolesOf(jwt));
                    exchange.getAttributes().put(GatewayAttributes.USER_EMAIL,
                            jwt.getClaimAsString("email"));
                    return chain.filter(exchange);
                })
                .onErrorResume(JwtException.class,
                        e -> Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token")));
    }

    private Mono<Void> validateClaims(Jwt jwt) {
        if (!"pathayam-identity".equals(jwt.getClaimAsString("iss"))) {
            return Mono.error(new JwtException("wrong issuer"));
        }
        List<String> aud = jwt.getAudience();
        if (aud == null || !aud.contains("pathayam")) {
            return Mono.error(new JwtException("wrong audience"));
        }
        String tokenType = jwt.getClaimAsString("tokenType");
        if (!"access".equals(tokenType)) {
            return Mono.error(new JwtException("wrong tokenType"));
        }
        Instant exp = jwt.getExpiresAt();
        Instant skew = Instant.now().plusSeconds(60);
        if (exp == null || exp.isBefore(skew.minusSeconds(120))) {
            return Mono.error(new JwtException("expired"));
        }
        return Mono.empty();
    }

    @SuppressWarnings("unchecked")
    private static List<String> rolesOf(Jwt jwt) {
        Object roles = jwt.getClaims().get("roles");
        return roles instanceof List<?> list ? (List<String>) list : List.of();
    }

    private static boolean isPublicPath(String path) {
        return path.startsWith("/auth/register")
                || path.startsWith("/auth/login")
                || path.startsWith("/auth/refresh")
                || path.startsWith("/auth/.well-known/")
                || path.startsWith("/actuator/health");
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
