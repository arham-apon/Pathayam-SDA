package com.pathayam.identity.security;

import java.util.regex.Pattern;

/**
 * Enforces the identity-service password policy:
 * 10..72 chars, at least one upper, one lower, one digit, one symbol.
 * 72 is the hard BCrypt ceiling; input longer than that is rejected rather
 * than silently truncated.
 */
public final class PasswordPolicyValidator {

    public static final int MIN_LENGTH = 10;
    public static final int MAX_LENGTH = 72; // BCrypt 72-byte ceiling

    private static final Pattern UPPER = Pattern.compile("[A-Z]");
    private static final Pattern LOWER = Pattern.compile("[a-z]");
    private static final Pattern DIGIT = Pattern.compile("[0-9]");
    private static final Pattern SYMBOL = Pattern.compile("[^A-Za-z0-9]");

    private PasswordPolicyValidator() {
    }

    public static boolean isValid(String password) {
        if (password == null) {
            return false;
        }
        if (password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
            return false;
        }
        return UPPER.matcher(password).find()
                && LOWER.matcher(password).find()
                && DIGIT.matcher(password).find()
                && SYMBOL.matcher(password).find();
    }
}
