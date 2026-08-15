package com.pathayam.rider.it;

import com.pathayam.rider.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Edge case B1: ten threads request concurrently -> exactly one 201, nine 409, enforced by uq_one_pending_per_rider. */
class OnePendingRequestIT extends AbstractIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void onlyOnePendingRequestWinsUnderConcurrency() throws InterruptedException {
        UUID riderId = UUID.randomUUID();
        createRiderProfile(riderId);

        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger created = new AtomicInteger();
        AtomicInteger conflicted = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    ResponseEntity<String> response = postRideRequest(riderId);
                    if (response.getStatusCode() == HttpStatus.CREATED) {
                        created.incrementAndGet();
                    } else if (response.getStatusCode() == HttpStatus.CONFLICT) {
                        conflicted.incrementAndGet();
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        ready.await();
        go.countDown();
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);

        assertThat(created.get()).isEqualTo(1);
        assertThat(conflicted.get()).isEqualTo(threads - 1);
    }

    private void createRiderProfile(UUID riderId) {
        HttpHeaders headers = riderHeaders(riderId);
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"fullName\":\"Rahim\",\"phone\":\"+8801700000001\",\"email\":\"r@test.com\"}";
        restTemplate.exchange("http://localhost:" + port + "/riders/me", HttpMethod.POST,
                new HttpEntity<>(body, headers), String.class);
    }

    private ResponseEntity<String> postRideRequest(UUID riderId) {
        HttpHeaders headers = riderHeaders(riderId);
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"pickupLatitude\":23.780636,\"pickupLongitude\":90.419325,\"pickupAddress\":\"Gulshan 1\","
                + "\"dropoffLatitude\":23.750890,\"dropoffLongitude\":90.393500,\"dropoffAddress\":\"Dhanmondi 27\","
                + "\"vehicleType\":\"CAR\"}";
        return restTemplate.exchange("http://localhost:" + port + "/riders/me/requests", HttpMethod.POST,
                new HttpEntity<>(body, headers), String.class);
    }

    private HttpHeaders riderHeaders(UUID riderId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", riderId.toString());
        headers.set("X-User-Roles", "RIDER");
        return headers;
    }
}
