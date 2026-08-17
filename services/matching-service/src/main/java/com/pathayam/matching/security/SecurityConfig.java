package com.pathayam.matching.security;

import static org.springframework.security.config.http.SessionCreationPolicy.STATELESS;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * This service used to permit every request and take the caller's identity straight from
 * the X-User-Id header. Its port is published, so anyone who could reach it could act as
 * any user simply by setting that header — the gateway was not a gate, only a suggestion.
 *
 * In jwks mode the access token is now verified against the identity service's JWKS and
 * the identity comes from the token. Header identity survives only in dev mode, which is
 * what lets a developer run this service on its own with nothing else started.
 */
@Configuration
public class SecurityConfig {

    @Value("${pathayam.security.mode:jwks}")
    String mode;

    @Value("${pathayam.security.jwks-uri:http://localhost:8081/auth/.well-known/jwks.json}")
    String jwksUri;

    @Bean
    SecurityFilterChain chain(HttpSecurity h) throws Exception {
        h.csrf(c -> c.disable()).sessionManagement(s -> s.sessionCreationPolicy(STATELESS));
        if ("dev".equalsIgnoreCase(mode)) {
            return h.authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
        }
        return h
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwkSetUri(jwksUri)))
                .build();
    }
}
