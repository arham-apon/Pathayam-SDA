package com.pathayam.matching.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class Identity {

    public UUID id(HttpServletRequest r) {
        String x = r.getHeader("X-User-Id");
        return x == null ? null : UUID.fromString(x);
    }

    public Set<String> roles(HttpServletRequest r) {
        return new HashSet<>(Arrays.asList(
                Optional.ofNullable(r.getHeader("X-User-Roles")).orElse("").split(",")));
    }

    public boolean has(HttpServletRequest r, String role) {
        return roles(r).contains(role);
    }
}
