package com.pathayam.notification.service;

import com.pathayam.notification.domain.Notification;
import com.pathayam.notification.domain.NotificationLog;
import com.pathayam.notification.domain.ProcessedEvent;
import com.pathayam.notification.events.EventEnvelope;
import com.pathayam.notification.repository.NotificationLogRepository;
import com.pathayam.notification.repository.NotificationRepository;
import com.pathayam.notification.repository.ProcessedEventRepository;
import com.pathayam.notification.template.NotificationTemplateService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Renders events into notifications and persists them atomically with the idempotency key.
 * The {@code processed_event} row is inserted in the <b>same transaction</b> as the notification
 * rows, so an at-least-once redelivery is a no-op. A concurrent redelivery of the same event id
 * races on the primary key and surfaces as a {@link DataIntegrityViolationException}, which is
 * treated as a duplicate and swallowed — the caller acks and moves on.
 */
@Service
public class NotificationEventProcessor {

    private static final Logger log = LoggerFactory.getLogger(NotificationEventProcessor.class);

    private final NotificationTemplateService templateService;
    private final ProcessedEventRepository processedEventRepository;
    private final NotificationRepository notificationRepository;
    private final NotificationLogRepository notificationLogRepository;

    public NotificationEventProcessor(NotificationTemplateService templateService,
                                      ProcessedEventRepository processedEventRepository,
                                      NotificationRepository notificationRepository,
                                      NotificationLogRepository notificationLogRepository) {
        this.templateService = templateService;
        this.processedEventRepository = processedEventRepository;
        this.notificationRepository = notificationRepository;
        this.notificationLogRepository = notificationLogRepository;
    }

    /**
     * @return {@code true} if the event was processed (or is a duplicate), {@code false} if the
     *         caller should treat it as a concurrent redelivery and ack as a no-op.
     */
    @Transactional
    public boolean process(EventEnvelope envelope) {
        if (processedEventRepository.existsById(envelope.eventId())) {
            return true;
        }

        // Idempotency key first, in the same transaction as the notification rows. In a rare
        // concurrent redelivery the unique constraint fires here; the transaction rolls back
        // (no partial rows) and the caller treats it as a duplicate.
        processedEventRepository.save(new ProcessedEvent(envelope.eventId()));
        processedEventRepository.flush();

        List<NotificationTemplateService.RenderedNotification> rendered;
        try {
            rendered = templateService.render(envelope);
        } catch (Exception e) {
            log.warn("event {} ({}) produced no notifications: {}", envelope.eventId(),
                    envelope.eventType(), e.getMessage());
            return true;
        }

        if (rendered.isEmpty()) {
            log.debug("event {} ({}) matched no template", envelope.eventId(), envelope.eventType());
            return true;
        }

        for (NotificationTemplateService.RenderedNotification r : rendered) {
            Notification notification = new Notification(UUID.randomUUID(), r.userId(), r.channel(),
                    r.template(), r.title(), r.body(), r.data());
            notificationRepository.save(notification);
            deliver(notification, envelope);
        }
        return true;
    }

    private void deliver(Notification notification, EventEnvelope envelope) {
        try {
            // Simulated delivery: log at INFO, write notification_log, mark SENT.
            log.info("delivering notification {} to user {}: [{}] {}",
                    notification.getId(), notification.getUserId(),
                    notification.getChannel(), notification.getBody());
            notificationLogRepository.save(new NotificationLog(notification.getId(),
                    envelope.eventType(), notification.getBody()));
            notification.markSent();
            notificationRepository.save(notification);
        } catch (Exception e) {
            // A broken delivery must not fail the business flow: mark FAILED and still ack.
            log.error("delivery failed for notification {} ({}): {}",
                    notification.getId(), envelope.eventType(), e.getMessage());
            notification.markFailed(e.getMessage() == null ? "delivery failed" : e.getMessage());
            notificationRepository.save(notification);
        }
    }
}
