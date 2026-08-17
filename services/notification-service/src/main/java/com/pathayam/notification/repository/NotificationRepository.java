package com.pathayam.notification.repository;

import com.pathayam.notification.domain.Notification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    Page<Notification> findByUserId(UUID userId, Pageable pageable);

    @Query("select n from Notification n where n.userId = :userId and n.readAt is null")
    Page<Notification> findUnreadPage(@Param("userId") UUID userId, Pageable pageable);

    @Query("select count(n) from Notification n where n.userId = :userId and n.readAt is null")
    long countUnread(@Param("userId") UUID userId);

    @Modifying
    @Query("update Notification n set n.readAt = current_timestamp where n.userId = :userId and n.readAt is null")
    int markAllRead(@Param("userId") UUID userId);

    @Query("select n from Notification n order by n.createdAt desc, n.id asc")
    Page<Notification> findAllOrdered(Pageable pageable);
}
