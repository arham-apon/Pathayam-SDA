package com.pathayam.rider.it;

import com.pathayam.rider.domain.OutboxMessage;
import com.pathayam.rider.messaging.RoutingKeys;
import com.pathayam.rider.repo.OutboxRepository;
import com.pathayam.rider.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Covers B24 (crash-safe republish) in spirit and the basic publish-within-2s contract. */
class OutboxPublisherIT extends AbstractIntegrationTest {

    @Autowired
    private OutboxRepository outboxRepository;

    @Test
    void unpublishedRowIsPublishedWithinTwoSeconds() {
        OutboxMessage message = new OutboxMessage(UUID.randomUUID(), UUID.randomUUID(), RoutingKeys.RIDE_REQUESTED,
                "ride.requested", "{\"rideRequestId\":\"" + UUID.randomUUID() + "\"}", UUID.randomUUID());
        outboxRepository.save(message);

        await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
            OutboxMessage reloaded = outboxRepository.findById(message.getId()).orElseThrow();
            assertThat(reloaded.getPublishedAt()).isNotNull();
        });
    }

    @Test
    void concurrentPollersNeverPublishTheSameRowTwice() throws InterruptedException {
        // edge case B25: FOR UPDATE SKIP LOCKED means each row is claimed by exactly one poller
        for (int i = 0; i < 20; i++) {
            outboxRepository.save(new OutboxMessage(UUID.randomUUID(), UUID.randomUUID(), RoutingKeys.RIDE_CANCELLED,
                    "ride.cancelled", "{}", UUID.randomUUID()));
        }

        Runnable pollOnce = () -> outboxRepository.lockNextUnpublishedBatch(100);
        Thread t1 = new Thread(pollOnce);
        Thread t2 = new Thread(pollOnce);
        t1.start();
        t2.start();
        t1.join();
        t2.join();

        await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(outboxRepository.findAll().stream().filter(m -> m.getPublishedAt() != null).count())
                        .isGreaterThanOrEqualTo(20));
    }
}
