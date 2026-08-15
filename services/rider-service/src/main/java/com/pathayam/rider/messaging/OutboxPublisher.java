package com.pathayam.rider.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.rider.domain.OutboxMessage;
import com.pathayam.rider.repo.OutboxRepository;
import com.pathayam.rider.util.TimeUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Publishes rows written by OutboxWriter to pathayam.events. Locks its batch
 * with SELECT ... FOR UPDATE SKIP LOCKED (see OutboxRepository) so a second
 * poller instance never re-publishes the same row (edge case B25). If the
 * process crashes after publish but before the published_at update commits,
 * the row is still unpublished on restart and is republished - safe only
 * because every consumer is idempotent (edge case B24).
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final int batchSize;

    public OutboxPublisher(OutboxRepository outboxRepository, RabbitTemplate rabbitTemplate,
                            ObjectMapper objectMapper,
                            @Value("${pathayam.outbox.batch-size:100}") int batchSize) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${pathayam.outbox.poll-delay-ms:500}")
    @Transactional
    public void publishPending() {
        List<OutboxMessage> batch = outboxRepository.lockNextUnpublishedBatch(batchSize);
        for (OutboxMessage message : batch) {
            try {
                publish(message);
                message.markPublished();
            } catch (Exception e) {
                log.error("Failed to publish outbox message {} on topic {}; will retry next poll", message.getId(),
                        message.getTopic(), e);
            }
        }
    }

    private void publish(OutboxMessage message) throws Exception {
        JsonNode payload = objectMapper.readTree(message.getPayload());
        EventEnvelope envelope = new EventEnvelope(
                message.getId(),
                message.getEventType(),
                TimeUtil.format(message.getCreatedAt()),
                1,
                message.getCorrelationId(),
                payload
        );
        rabbitTemplate.convertAndSend(RoutingKeys.EXCHANGE, message.getTopic(), envelope);
    }
}
