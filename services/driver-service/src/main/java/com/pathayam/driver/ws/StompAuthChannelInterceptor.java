package com.pathayam.driver.ws;

import com.pathayam.driver.repo.DriverTripHistoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.UUID;

/**
 * Authenticates the STOMP CONNECT frame and authorises SUBSCRIBE frames
 * against /topic/trip/{tripId}/driver-location. Without this, any
 * authenticated user could subscribe to any trip and follow a stranger
 * around the city in real time (edge cases B51, B52).
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompAuthChannelInterceptor.class);
    private static final java.util.regex.Pattern TRIP_TOPIC =
            java.util.regex.Pattern.compile("^/topic/trip/([0-9a-fA-F-]{36})/driver-location$");

    private final String securityMode;
    private final ObjectProvider<JwtDecoder> jwtDecoderProvider;
    private final DriverTripHistoryRepository driverTripHistoryRepository;

    public StompAuthChannelInterceptor(@Value("${pathayam.security.mode:jwks}") String securityMode,
                                        ObjectProvider<JwtDecoder> jwtDecoderProvider,
                                        DriverTripHistoryRepository driverTripHistoryRepository) {
        this.securityMode = securityMode;
        this.jwtDecoderProvider = jwtDecoderProvider;
        this.driverTripHistoryRepository = driverTripHistoryRepository;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            String userId = authenticate(accessor);
            if (userId == null) {
                // edge case B52: CONNECT with no credentials is rejected
                throw new StompAuthorizationException("STOMP CONNECT requires valid credentials");
            }
            accessor.setUser(new StompPrincipal(userId));
        } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            UUID tripId = parseTripId(accessor.getDestination());
            if (tripId != null) {
                Principal user = accessor.getUser();
                if (user == null || !isParticipant(user.getName(), tripId)) {
                    // edge case B51: subscribe to someone else's trip is rejected
                    log.warn("Rejected SUBSCRIBE to trip {} by principal {}", tripId,
                            user == null ? "anonymous" : user.getName());
                    throw new StompAuthorizationException("Not authorized to subscribe to this trip");
                }
            }
        }
        return message;
    }

    private String authenticate(StompHeaderAccessor accessor) {
        if ("dev".equalsIgnoreCase(securityMode)) {
            String userId = accessor.getFirstNativeHeader("X-User-Id");
            if (userId == null) {
                return null;
            }
            try {
                UUID.fromString(userId);
                return userId;
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        String authorization = accessor.getFirstNativeHeader("Authorization");
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        JwtDecoder decoder = jwtDecoderProvider.getIfAvailable();
        if (decoder == null) {
            return null;
        }
        try {
            Jwt jwt = decoder.decode(authorization.substring(7).trim());
            return jwt.getSubject();
        } catch (Exception e) {
            return null;
        }
    }

    private UUID parseTripId(String destination) {
        if (destination == null) {
            return null;
        }
        var matcher = TRIP_TOPIC.matcher(destination);
        if (!matcher.matches()) {
            return null;
        }
        try {
            return UUID.fromString(matcher.group(1));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean isParticipant(String userId, UUID tripId) {
        return driverTripHistoryRepository.findById(tripId)
                .map(h -> userId.equals(h.getDriverId().toString()) || userId.equals(h.getRiderId().toString()))
                .orElse(false);
    }
}
