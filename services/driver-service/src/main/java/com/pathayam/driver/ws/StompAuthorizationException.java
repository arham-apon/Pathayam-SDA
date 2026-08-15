package com.pathayam.driver.ws;

/** Thrown from the inbound channel interceptor to reject a STOMP CONNECT or SUBSCRIBE frame. */
public class StompAuthorizationException extends RuntimeException {
    public StompAuthorizationException(String message) {
        super(message);
    }
}
