package com.pathayam.notification.web;

import com.pathayam.notification.domain.Notification;
import com.pathayam.notification.security.CurrentUser;
import com.pathayam.notification.service.NotificationQueryService;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/notifications")
public class NotificationController {

    private final NotificationQueryService queryService;
    private final CurrentUser currentUser;

    public NotificationController(NotificationQueryService queryService, CurrentUser currentUser) {
        this.queryService = queryService;
        this.currentUser = currentUser;
    }

    @GetMapping
    public Page<Notification> list(@RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "20") int size,
                                   @RequestParam(defaultValue = "false") boolean unreadOnly) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be >= 0");
        }
        return queryService.list(currentUser.id(), page, size, unreadOnly);
    }

    @GetMapping("/unread-count")
    public UnreadCount unreadCount() {
        return new UnreadCount(queryService.unreadCount(currentUser.id()));
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<Void> markRead(@PathVariable UUID id) {
        if (!queryService.markRead(currentUser.id(), id)) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/read-all")
    public ResponseEntity<Void> markAllRead() {
        queryService.markAllRead(currentUser.id());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/user/{userId}")
    public Page<Notification> adminList(@PathVariable UUID userId,
                                        @RequestParam(defaultValue = "0") int page,
                                        @RequestParam(defaultValue = "20") int size) {
        if (!currentUser.hasRole("ADMIN")) {
            throw new org.springframework.security.access.AccessDeniedException("ADMIN only");
        }
        return queryService.adminList(userId, page, size);
    }

    public record UnreadCount(long count) {
    }
}
