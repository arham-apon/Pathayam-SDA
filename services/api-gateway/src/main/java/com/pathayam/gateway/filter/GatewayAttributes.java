package com.pathayam.gateway.filter;

/**
 * Attribute keys used to pass validated identity between gateway filters.
 */
public final class GatewayAttributes {

    public static final String USER_ID = "pathayam.userId";
    public static final String USER_ROLES = "pathayam.userRoles";
    public static final String USER_EMAIL = "pathayam.userEmail";
    public static final String CORRELATION_ID = "pathayam.correlationId";
    public static final String PUBLIC_PATH = "pathayam.publicPath";

    private GatewayAttributes() {
    }
}
