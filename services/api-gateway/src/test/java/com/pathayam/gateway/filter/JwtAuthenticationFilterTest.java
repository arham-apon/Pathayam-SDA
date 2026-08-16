package com.pathayam.gateway.filter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    @Mock
    ReactiveJwtDecoder jwtDecoder;

    private JwtAuthenticationFilter filter() {
        return new JwtAuthenticationFilter(jwtDecoder, "jwks",
                "http://localhost:8081/auth/.well-known/jwks.json");
    }

    private MockServerWebExchange protectedRequest(String authHeader) {
        MockServerHttpRequest.BaseBuilder<?> b = MockServerHttpRequest.get("/drivers/1");
        if (authHeader != null) {
            b.header("Authorization", authHeader);
        }
        return MockServerWebExchange.from(b.build());
    }

    private Jwt validJwt(String aud, Instant issuedAt, Instant exp, String tokenType) {
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .issuer("pathayam-identity")
                .audience(aud == null ? List.of() : List.of(aud))
                .claim("tokenType", tokenType)
                .subject("user-uuid")
                .claim("email", "rider@example.com")
                .claim("roles", List.of("RIDER"))
                .issuedAt(issuedAt)
                .expiresAt(exp)
                .build();
    }

    @Test
    void missingBearerTokenReturns401() {
        Throwable t = catchThrowable(() ->
                filter().filter(protectedRequest(null), ex -> Mono.empty()).block());
        assertThat(t).isInstanceOf(ResponseStatusException.class);
        assertThat(((ResponseStatusException) t).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void decoderRejectionReturns401() {
        when(jwtDecoder.decode(any(String.class)))
                .thenReturn(Mono.error(new JwtException("algorithm none/HS256 rejected")));
        Throwable t = catchThrowable(() ->
                filter().filter(protectedRequest("Bearer some-token"), ex -> Mono.empty()).block());
        assertThat(t).isInstanceOf(ResponseStatusException.class);
        assertThat(((ResponseStatusException) t).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void wrongAudienceReturns401() {
        Jwt wrongAud = validJwt("other-app", Instant.now().minusSeconds(60),
                Instant.now().plusSeconds(300), "access");
        when(jwtDecoder.decode(any(String.class))).thenReturn(Mono.just(wrongAud));
        Throwable t = catchThrowable(() ->
                filter().filter(protectedRequest("Bearer token"), ex -> Mono.empty()).block());
        assertThat(t).isInstanceOf(ResponseStatusException.class);
        assertThat(((ResponseStatusException) t).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void wrongTokenTypeReturns401() {
        Jwt refresh = validJwt("pathayam", Instant.now().minusSeconds(60),
                Instant.now().plusSeconds(300), "refresh");
        when(jwtDecoder.decode(any(String.class))).thenReturn(Mono.just(refresh));
        Throwable t = catchThrowable(() ->
                filter().filter(protectedRequest("Bearer token"), ex -> Mono.empty()).block());
        assertThat(t).isInstanceOf(ResponseStatusException.class);
        assertThat(((ResponseStatusException) t).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void exp120sInPastReturns401() {
        Jwt expired = validJwt("pathayam", Instant.now().minusSeconds(200),
                Instant.now().minusSeconds(120), "access");
        when(jwtDecoder.decode(any(String.class))).thenReturn(Mono.just(expired));
        Throwable t = catchThrowable(() ->
                filter().filter(protectedRequest("Bearer token"), ex -> Mono.empty()).block());
        assertThat(t).isInstanceOf(ResponseStatusException.class);
        assertThat(((ResponseStatusException) t).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void exp30sInPastAcceptedWithinSkew() {
        Jwt skewOk = validJwt("pathayam", Instant.now().minusSeconds(60),
                Instant.now().minusSeconds(30), "access");
        when(jwtDecoder.decode(any(String.class))).thenReturn(Mono.just(skewOk));
        AtomicBoolean reached = new AtomicBoolean();
        MockServerWebExchange exchange = protectedRequest("Bearer token");
        filter().filter(exchange, ex -> {
            reached.set(true);
            return Mono.empty();
        }).block();
        assertThat(reached).isTrue();
        assertThat((String) exchange.getAttribute(GatewayAttributes.USER_ID)).isEqualTo("user-uuid");
        assertThat((List<String>) exchange.getAttribute(GatewayAttributes.USER_ROLES))
                .containsExactly("RIDER");
    }

    @Test
    void publicPathBypassesValidation() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/auth/login").build());
        AtomicBoolean reached = new AtomicBoolean();
        filter().filter(exchange, ex -> {
            reached.set(true);
            return Mono.empty();
        }).block();
        assertThat(reached).isTrue();
    }
}
