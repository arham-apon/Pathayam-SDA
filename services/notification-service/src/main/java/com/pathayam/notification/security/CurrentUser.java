package com.pathayam.notification.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Resolves the authenticated user id and roles from the current SecurityContext. In jwks
 * mode it is the JWT subject/roles; in dev mode it is the X-User-Id / X-User-Roles from
 * the DevUserFilter.
 */
@Component
public class CurrentUser {

    public UUID id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new CurrentUserMissingException();
        }
        // In jwks mode the resource server puts a Jwt here, not a String. Casting
        // straight to String threw ClassCastException on every authenticated request,
        // so this only ever worked in dev mode, where DevUserFilter sets a String.
        Object principal = auth.getPrincipal();
        String subject = principal instanceof Jwt jwt ? jwt.getSubject() : String.valueOf(principal);
        if (subject == null || subject.isBlank()) {
            throw new CurrentUserMissingException();
        }
        return UUID.fromString(subject);
    }

    public boolean hasRole(String role) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return false;
        }
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(a -> a.equals("ROLE_" + role));
    }

    public static class CurrentUserMissingException extends RuntimeException {
        public CurrentUserMissingException() {
            super("no authenticated user");
        }
    }
}
