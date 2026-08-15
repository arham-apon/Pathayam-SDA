package com.pathayam.rider.security;

import com.pathayam.rider.web.ForbiddenException;
import com.pathayam.rider.web.UnauthenticatedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The single place identity is read from. Caller identity comes only from
 * the authenticated principal (X-User-Id in dev mode, JWT sub in jwks mode) -
 * never from a request body or query parameter, per the frozen security rule.
 */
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
