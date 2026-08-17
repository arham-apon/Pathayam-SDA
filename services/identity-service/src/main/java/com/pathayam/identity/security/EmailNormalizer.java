package com.pathayam.identity.security;

import java.util.Locale;

/**
 * Normalises an email address for uniqueness checks and storage: trims surrounding
 * whitespace and lowercases (root locale only). The operation is idempotent.
 */
public final class EmailNormalizer {

    private EmailNormalizer() {
    }

    public static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
