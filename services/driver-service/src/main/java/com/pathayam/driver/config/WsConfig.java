package com.pathayam.driver.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.driver.ws.StompAuthChannelInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.util.List;

/**
 * STOMP over SockJS live tracking (arham_apon_utsho.md §3.7). Known
 * limitation, documented rather than hidden: Spring's in-memory
 * SimpleBroker used by enableSimpleBroker("/topic") is single-instance.
 * Scaling this service horizontally would require an external broker relay
 * (e.g. enableStompBrokerRelay against RabbitMQ's STOMP plugin) so that a
 * subscriber connected to instance A still receives a publish handled by
 * instance B.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WsConfig implements WebSocketMessageBrokerConfigurer {

    private final String frontendOrigin;
    private final StompAuthChannelInterceptor authChannelInterceptor;
    private final ObjectMapper objectMapper;

    public WsConfig(@Value("${frontend.origin:http://localhost:3000}") String frontendOrigin,
                     StompAuthChannelInterceptor authChannelInterceptor, ObjectMapper objectMapper) {
        this.frontendOrigin = frontendOrigin;
        this.authChannelInterceptor = authChannelInterceptor;
        this.objectMapper = objectMapper;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws/driver-location")
                .setAllowedOriginPatterns(frontendOrigin)
                .withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authChannelInterceptor);
    }

    @Override
    public boolean configureMessageConverters(List<MessageConverter> messageConverters) {
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        converter.setObjectMapper(objectMapper);
        messageConverters.add(converter);
        return false;
    }
}
