package com.pathayam.identity.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * dev-mode authentication: builds an Authentication from the X-User-Id / X-User-Roles
 * headers and skips JWT validation. Returns 401 if X-User-Id is missing or not a UUID.
 */
public class DevUserFilter extends OncePerRequestFilter {

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri.startsWith("/auth/register")
                || uri.startsWith("/auth/login")
                || uri.startsWith("/auth/refresh")
                || uri.startsWith("/auth/.well-known/")
                || uri.startsWith("/actuator/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String userId = request.getHeader("X-User-Id");
        if (userId == null) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Missing X-User-Id in dev mode");
            return;
        }
        try {
            UUID.fromString(userId);
        } catch (IllegalArgumentException e) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "X-User-Id must be a UUID in dev mode");
            return;
        }
        List<SimpleGrantedAuthority> authorities = parseRoles(request.getHeader("X-User-Roles"));
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(userId, null, authorities);
        SecurityContextHolder.getContext().setAuthentication(auth);
        filterChain.doFilter(request, response);
    }

    static List<SimpleGrantedAuthority> parseRoles(String roles) {
        if (roles == null || roles.isBlank()) {
            return List.of();
        }
        return Arrays.stream(roles.split(","))
                .map(String::trim)
                .filter(r -> !r.isEmpty())
                .map(r -> new SimpleGrantedAuthority("ROLE_" + r))
                .toList();
    }
}
