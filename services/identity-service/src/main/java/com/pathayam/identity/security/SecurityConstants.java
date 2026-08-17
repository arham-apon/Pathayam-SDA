package com.pathayam.identity.security;

/**
 * Constants shared across the identity package.
 */
public final class SecurityConstants {

    public static final String ISSUER = "pathayam-identity";
    public static final String AUDIENCE = "pathayam";
    public static final long ACCESS_TTL_SECONDS = 900;
    public static final long REFRESH_TTL_SECONDS = 30L * 24 * 3600;
    public static final long CLOCK_SKEW_SECONDS = 60;
    public static final int LOCK_THRESHOLD = 5;
    public static final long LOCK_DURATION_SECONDS = 15L * 60;
    public static final String ACCESS_TOKEN_TYPE = "access";
    public static final String REFRESH_TOKEN_TYPE = "refresh";

    private SecurityConstants() {
    }
}
