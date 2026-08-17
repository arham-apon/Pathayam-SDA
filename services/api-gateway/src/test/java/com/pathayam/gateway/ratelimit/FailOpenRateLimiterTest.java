package com.pathayam.gateway.ratelimit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FailOpenRateLimiterTest {

    private static List<ILoggingEvent> attachListAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(FailOpenRateLimiter.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender.list;
    }

    private final RateLimiter<RedisRateLimiter.Config> delegate = mock(RateLimiter.class);

    @Test
    void failsOpenWhenDelegateErrorsAndLogsWarn() {
        List<ILoggingEvent> events = attachListAppender();
        when(delegate.isAllowed("default", "user-1"))
                .thenReturn(Mono.error(new IllegalStateException("Redis connection refused")));

        FailOpenRateLimiter limiter = new FailOpenRateLimiter(delegate);

        RateLimiter.Response response = limiter.isAllowed("default", "user-1").block();

        assertThat(response.isAllowed()).isTrue();
        List<ILoggingEvent> warns = events.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .toList();
        assertThat(warns).isNotEmpty();
        assertThat(warns.get(0).getFormattedMessage())
                .contains("failing open")
                .contains("Redis connection refused");
    }

    @Test
    void deniesWhenDelegateDeniesAndAddsRetryAfter() {
        Map<String, String> headers = new HashMap<>();
        headers.put("X-RateLimit-Remaining", "0");
        when(delegate.isAllowed("auth-login", "1.2.3.4"))
                .thenReturn(Mono.just(new RateLimiter.Response(false, headers)));

        FailOpenRateLimiter limiter = new FailOpenRateLimiter(delegate);

        RateLimiter.Response response = limiter.isAllowed("auth-login", "1.2.3.4").block();

        assertThat(response.isAllowed()).isFalse();
        assertThat(response.getHeaders()).containsEntry("Retry-After", "1")
                .containsEntry("X-RateLimit-Remaining", "0");
    }

    @Test
    void passesAllowedThroughWithoutTouchingHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("X-RateLimit-Remaining", "39");
        when(delegate.isAllowed("default", "user-2"))
                .thenReturn(Mono.just(new RateLimiter.Response(true, headers)));

        FailOpenRateLimiter limiter = new FailOpenRateLimiter(delegate);

        RateLimiter.Response response = limiter.isAllowed("default", "user-2").block();

        assertThat(response.isAllowed()).isTrue();
        assertThat(response.getHeaders()).containsEntry("X-RateLimit-Remaining", "39")
                .doesNotContainKey("Retry-After");
    }

    @Test
    void warnIsThrottled() {
        List<ILoggingEvent> events = attachListAppender();
        when(delegate.isAllowed("default", "user-3"))
                .thenReturn(Mono.error(new IllegalStateException("down")));

        FailOpenRateLimiter limiter = new FailOpenRateLimiter(delegate, Duration.ofMinutes(5));
        limiter.isAllowed("default", "user-3").block();
        limiter.isAllowed("default", "user-3").block();

        long warnCount = events.stream().filter(e -> e.getLevel() == Level.WARN).count();
        assertThat(warnCount).isEqualTo(1);
    }
}