package com.pathayam.identity.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Resolves the authenticated user id from the current SecurityContext. In jwks mode
 * it is the JWT subject; in dev mode it is the X-User-Id from the DevUserFilter.
 */
@Component
public class CurrentUser {

    public UUID id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            throw new CurrentUserMissingException();
        }
        String principal = (String) auth.getPrincipal();
        return UUID.fromString(principal);
    }

    public static class CurrentUserMissingException extends RuntimeException {
        public CurrentUserMissingException() {
            super("no authenticated user");
        }
    }
}
