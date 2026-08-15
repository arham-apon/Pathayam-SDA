package com.pathayam.driver.config;

import com.pathayam.driver.security.DevHeaderAuthenticationFilter;
import com.pathayam.driver.security.JwtRolesConverter;
import com.pathayam.driver.security.RestAccessDeniedHandler;
import com.pathayam.driver.security.RestAuthenticationEntryPoint;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Note on /ws/**: the SockJS HTTP handshake is permitted through this filter
 * chain, but that does not mean the WebSocket session is unauthenticated -
 * StompAuthChannelInterceptor (see the ws package) independently validates
 * the STOMP CONNECT frame's credentials and rejects unauthenticated
 * connections and unauthorized SUBSCRIBE frames (edge cases B51, B52).
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Value("${pathayam.security.mode:jwks}")
    private String securityMode;

    @PostConstruct
    void warnIfDevMode() {
        if ("dev".equalsIgnoreCase(securityMode)) {
            log.warn("pathayam.security.mode=dev is active - JWT validation is DISABLED and identity is taken "
                    + "directly from X-User-Id/X-User-Roles headers. Never use this mode in a deployed environment.");
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = "pathayam.security", name = "mode", havingValue = "dev")
    public SecurityFilterChain devFilterChain(HttpSecurity http, RestAuthenticationEntryPoint entryPoint,
                                               RestAccessDeniedHandler accessDeniedHandler) throws Exception {
        http.csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/ws/**").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(eh -> eh
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(new DevHeaderAuthenticationFilter(), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "pathayam.security", name = "mode", havingValue = "jwks", matchIfMissing = true)
    public SecurityFilterChain jwksFilterChain(HttpSecurity http, RestAuthenticationEntryPoint entryPoint,
                                                RestAccessDeniedHandler accessDeniedHandler) throws Exception {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new JwtRolesConverter());

        http.csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/ws/**").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(eh -> eh
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)));
        return http.build();
    }
}
