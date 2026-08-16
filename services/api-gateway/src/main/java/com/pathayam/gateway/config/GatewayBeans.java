package com.pathayam.gateway.config;

import com.pathayam.gateway.ratelimit.FailOpenRateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.publisher.Mono;

import java.util.Optional;

@Configuration
public class GatewayBeans {

    /**
     * The default rate limiter for the RequestRateLimiter filter. Wraps the
     * built-in RedisRateLimiter so a Redis outage fails open (A38) and 429
     * responses carry a Retry-After header.
     */
    @Bean
    @Primary
    public RateLimiter failOpenRateLimiter(RedisRateLimiter redisRateLimiter,
                                           ReactiveStringRedisTemplate reactiveStringRedisTemplate) {
        return new FailOpenRateLimiter(redisRateLimiter, reactiveStringRedisTemplate);
    }

    /**
     * Per-user rate limit key: the authenticated X-User-Id header if present,
     * otherwise the client IP.
     */
    @Bean
    @Primary
    public KeyResolver userKeyResolver() {
        return exchange -> Mono.just(
                Optional.ofNullable(exchange.getRequest().getHeaders().getFirst("X-User-Id"))
                        .filter(s -> !s.isBlank())
                        .orElseGet(() -> Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                                .map(a -> a.getAddress().getHostAddress())
                                .orElse("anonymous")));
    }

    /**
     * Client-IP key for the tighter auth login/register limit.
     */
    @Bean
    public KeyResolver ipKeyResolver() {
        return exchange -> Mono.just(
                Optional.ofNullable(exchange.getRequest().getRemoteAddress())
                        .map(a -> a.getAddress().getHostAddress())
                        .orElse("unknown"));
    }
}
