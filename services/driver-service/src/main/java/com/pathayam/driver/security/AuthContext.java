package com.pathayam.driver.security;

import com.pathayam.driver.web.ForbiddenException;
import com.pathayam.driver.web.UnauthenticatedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class AuthContext {

    public UUID currentUserId() {
        Authentication auth = requireAuthenticated();
        try {
            return UUID.fromString(auth.getName());
        } catch (IllegalArgumentException e) {
            throw new UnauthenticatedException("Authenticated principal is not a valid user id");
        }
    }

    public Set<String> currentRoles() {
        Authentication auth = requireAuthenticated();
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .map(a -> a.startsWith("ROLE_") ? a.substring(5) : a)
                .collect(Collectors.toSet());
    }

    public void requireRole(String role) {
        if (!currentRoles().contains(role)) {
            throw new ForbiddenException("This action requires the " + role + " role");
        }
    }

    public boolean hasRole(String role) {
        return currentRoles().contains(role);
    }

    private Authentication requireAuthenticated() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new UnauthenticatedException("Authentication is required");
        }
        return auth;
    }
}
