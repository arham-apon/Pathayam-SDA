package com.pathayam.notification.service;

import com.pathayam.notification.domain.Notification;
import com.pathayam.notification.repository.NotificationRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Read/update operations backing the notification REST endpoints.
 */
@Service
public class NotificationQueryService {

    private static final int MAX_SIZE = 100;

    private final NotificationRepository notificationRepository;

    public NotificationQueryService(NotificationRepository notificationRepository) {
        this.notificationRepository = notificationRepository;
    }

    @Transactional(readOnly = true)
    public Page<Notification> list(UUID userId, int page, int size, boolean unreadOnly) {
        int clampedSize = Math.min(Math.max(size, 1), MAX_SIZE);
        Pageable pageable = PageRequest.of(page, clampedSize,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.ASC, "id")));
        if (unreadOnly) {
            return notificationRepository.findUnreadPage(userId, pageable);
        }
        return notificationRepository.findByUserId(userId, pageable);
    }

    @Transactional(readOnly = true)
    public long unreadCount(UUID userId) {
        return notificationRepository.countUnread(userId);
    }

    @Transactional
    public boolean markRead(UUID userId, UUID notificationId) {
        Optional<Notification> found = notificationRepository.findById(notificationId);
        if (found.isEmpty() || !found.get().getUserId().equals(userId)) {
            // 404 whether not found OR not owned by the caller — do not confirm existence.
            return false;
        }
        found.get().markRead();
        notificationRepository.save(found.get());
        return true;
    }

    @Transactional
    public void markAllRead(UUID userId) {
        notificationRepository.markAllRead(userId);
    }

    @Transactional(readOnly = true)
    public Page<Notification> adminList(UUID userId, int page, int size) {
        int clampedSize = Math.min(Math.max(size, 1), MAX_SIZE);
        Pageable pageable = PageRequest.of(page, clampedSize,
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.ASC, "id")));
        return notificationRepository.findByUserId(userId, pageable);
    }
}
