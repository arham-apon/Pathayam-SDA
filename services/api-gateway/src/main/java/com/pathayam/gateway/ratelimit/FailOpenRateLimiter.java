package com.pathayam.gateway.ratelimit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.ratelimit.RateLimiter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.data.redis.connection.ReactiveRedisConnection;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Wraps the built-in RedisRateLimiter so a cache outage never takes the platform
 * down (edge case A38). The delegate already fails open internally, so to make
 * the outage observable this wrapper periodically pings Redis and logs a
 * throttled WARN while it is unreachable, allowing every request meanwhile. It
 * also stamps a Retry-After header on 429 responses so clients back off
 * (A32/A33).
 */
public class FailOpenRateLimiter implements RateLimiter<RedisRateLimiter.Config> {

    private static final Logger log = LoggerFactory.getLogger(FailOpenRateLimiter.class);
    private static final String RETRY_AFTER = "Retry-After";
    private static final String DEFAULT_RETRY_AFTER = "1";

    private final RateLimiter<RedisRateLimiter.Config> delegate;
    private final ReactiveStringRedisTemplate redis;
    private final Duration probeInterval;
    private final Duration warnInterval;
    private final AtomicReference<Instant> lastProbeAt = new AtomicReference<>(Instant.EPOCH);
    private final AtomicReference<Instant> lastWarnAt = new AtomicReference<>(Instant.EPOCH);
    private final AtomicBoolean redisHealthy = new AtomicBoolean(true);

    public FailOpenRateLimiter(RateLimiter<RedisRateLimiter.Config> delegate) {
        this(delegate, null, Duration.ofSeconds(5), Duration.ofSeconds(5));
    }

    public FailOpenRateLimiter(RateLimiter<RedisRateLimiter.Config> delegate, Duration warnInterval) {
        this(delegate, null, Duration.ofSeconds(5), warnInterval);
    }

    public FailOpenRateLimiter(RateLimiter<RedisRateLimiter.Config> delegate, ReactiveStringRedisTemplate redis) {
        this(delegate, redis, Duration.ofSeconds(5), Duration.ofSeconds(5));
    }

    public FailOpenRateLimiter(RateLimiter<RedisRateLimiter.Config> delegate, ReactiveStringRedisTemplate redis,
                               Duration probeInterval, Duration warnInterval) {
        this.delegate = delegate;
        this.redis = redis;
        this.probeInterval = probeInterval;
        this.warnInterval = warnInterval;
    }

    @Override
    public Mono<Response> isAllowed(String routeId, String id) {
        return probeRedis()
                .flatMap(up -> up ? delegate.isAllowed(routeId, id) : Mono.just(new Response(true, Map.of())))
                .map(this::withRetryAfter)
                .onErrorResume(t -> {
                    warnFailOpen(t);
                    return Mono.just(new Response(true, Map.of()));
                });
    }

    private Mono<Boolean> probeRedis() {
        if (redis == null) {
            return Mono.just(true);
        }
        Instant now = Instant.now();
        Instant last = lastProbeAt.get();
        if (now.isBefore(last.plus(probeInterval))) {
            return Mono.just(redisHealthy.get());
        }
        if (!lastProbeAt.compareAndSet(last, now)) {
            return Mono.just(redisHealthy.get());
        }
        return redis.execute(ReactiveRedisConnection::ping)
                .next()
                .map(pong -> {
                    redisHealthy.set(true);
                    return true;
                })
                .onErrorResume(t -> {
                    redisHealthy.set(false);
                    warnFailOpen(t);
                    return Mono.just(false);
                });
    }

    @Override
    public Class<RedisRateLimiter.Config> getConfigClass() {
        return RedisRateLimiter.Config.class;
    }

    @Override
    public RedisRateLimiter.Config newConfig() {
        return new RedisRateLimiter.Config();
    }

    @Override
    public Map<String, RedisRateLimiter.Config> getConfig() {
        return Collections.emptyMap();
    }

    private Response withRetryAfter(Response response) {
        if (response.isAllowed()) {
            return response;
        }
        Map<String, String> headers = new HashMap<>(response.getHeaders());
        headers.putIfAbsent(RETRY_AFTER, DEFAULT_RETRY_AFTER);
        return new Response(false, headers);
    }

    private void warnFailOpen(Throwable t) {
        Instant now = Instant.now();
        Instant last = lastWarnAt.get();
        if (now.isAfter(last.plus(warnInterval)) && lastWarnAt.compareAndSet(last, now)) {
            log.warn("Rate limiter backend (Redis) unavailable: {} — failing open, allowing request", t.getMessage());
        }
    }
}