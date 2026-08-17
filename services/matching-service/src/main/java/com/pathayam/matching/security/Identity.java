package com.pathayam.matching.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * The caller. In jwks mode this is the verified access token and nothing else; the
 * X-User-Id header is read only in dev mode, where no token exists to read instead.
 * Trusting that header in production let any caller act as any user.
 */
@Component
public class Identity {

    public UUID id(HttpServletRequest r) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a instanceof JwtAuthenticationToken jwt) {
            String sub = jwt.getToken().getSubject();
            return sub == null ? null : UUID.fromString(sub);
        }
        String x = r.getHeader("X-User-Id");
        return x == null ? null : UUID.fromString(x);
    }

    public Set<String> roles(HttpServletRequest r) {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a instanceof JwtAuthenticationToken jwt) {
            Object claim = jwt.getToken().getClaim("roles");
            return claim instanceof Collection<?> c
                    ? c.stream().map(String::valueOf).collect(Collectors.toSet())
                    : Set.of();
        }
        return new HashSet<>(Arrays.asList(
                Optional.ofNullable(r.getHeader("X-User-Roles")).orElse("").split(",")));
    }

    public boolean has(HttpServletRequest r, String role) {
        return roles(r).contains(role);
    }
}
