package com.pathayam.gateway.it;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Duration;

/**
 * Base class for gateway integration tests. Starts the shared backends and a
 * WebTestClient bound to the running gateway. Every test starts with a clean
 * set of circuit breakers so the breaker-trip tests never leak into other tests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class GatewayITBase {

    @LocalServerPort
    protected int port;

    @Autowired
    protected CircuitBreakerRegistry circuitBreakerRegistry;

    protected WebTestClient client;

    @BeforeAll
    static void startInfra() {
        GatewayTestInfra.start();
        GatewayTestInfra.stubJwks();
    }

    @BeforeEach
    void resetCircuitBreakersAndClient() {
        circuitBreakerRegistry.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        client = WebTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .responseTimeout(Duration.ofSeconds(30))
                .build();
    }
}