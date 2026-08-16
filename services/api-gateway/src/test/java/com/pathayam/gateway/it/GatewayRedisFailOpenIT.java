package com.pathayam.gateway.it;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pathayam.gateway.ratelimit.FailOpenRateLimiter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A38: when Redis is unreachable the rate limiter fails OPEN — the request is
 * still allowed and a WARN is logged. A cache outage must not take the platform
 * down. Note: this intentionally does NOT start a Redis container (unlike
 * GatewayRedisITBase) so the dead-port property is the effective Redis config.
 */
class GatewayRedisFailOpenIT extends GatewayITBase {

    private static final String RIDER_USER = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void redisDown(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.port", () -> 9);
    }

    @BeforeEach
    void resetWireMock() {
        GatewayTestInfra.WIREMOCK.resetAll();
        GatewayTestInfra.stubJwks();
        GatewayTestInfra.WIREMOCK.stubFor(get(urlEqualTo("/riders/requests")).willReturn(ok("{\"ok\":true}")));
    }

    @Test
    void a38RedisDownStillAllowsRequestAndLogsWarn() {
        Logger logger = (Logger) LoggerFactory.getLogger(FailOpenRateLimiter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            client.get().uri("/riders/requests")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + GatewayTestInfra.tokenFor(RIDER_USER, List.of("RIDER")))
                    .exchange()
                    .expectStatus().isOk();

            List<ILoggingEvent> warns = appender.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN)
                    .toList();
            assertThat(warns).isNotEmpty();
            assertThat(warns.get(0).getFormattedMessage())
                    .contains("failing open")
                    .contains("Redis");
        } finally {
            logger.detachAppender(appender);
        }
    }
}