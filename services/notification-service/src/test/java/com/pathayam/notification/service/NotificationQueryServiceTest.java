package com.pathayam.notification.service;

import com.pathayam.notification.domain.Notification;
import com.pathayam.notification.repository.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationQueryServiceTest {

    @Mock
    NotificationRepository notificationRepository;
    @InjectMocks
    NotificationQueryService service;

    @Test
    void sizeIsClampedToOneHundred() {
        UUID userId = UUID.randomUUID();
        service.list(userId, 0, 5000, false);
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(notificationRepository).findByUserId(eq(userId), captor.capture());
        assertThat(captor.getValue().getPageSize()).isEqualTo(100);
    }

    @Test
    void paginationUsesCreatedAtDescThenIdAscAsTieBreaker() {
        UUID userId = UUID.randomUUID();
        service.list(userId, 0, 20, false);
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(notificationRepository).findByUserId(eq(userId), captor.capture());

        Sort sort = captor.getValue().getSort();
        Sort.Order createdAt = sort.getOrderFor("createdAt");
        Sort.Order id = sort.getOrderFor("id");
        assertThat(createdAt).isNotNull();
        assertThat(createdAt.getDirection()).isEqualTo(Sort.Direction.DESC);
        assertThat(id).isNotNull();
        assertThat(id.getDirection()).isEqualTo(Sort.Direction.ASC);
    }

    @Test
    void markReadForAnotherUsersNotificationReturnsFalse() {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        Notification n = new Notification(UUID.randomUUID(), owner, "PUSH", "T", "Title", "Body", "{}");
        when(notificationRepository.findById(n.getId())).thenReturn(Optional.of(n));
        assertThat(service.markRead(other, n.getId())).isFalse();
    }

    @Test
    void markReadForOwnedNotificationReturnsTrue() {
        UUID owner = UUID.randomUUID();
        Notification n = new Notification(UUID.randomUUID(), owner, "PUSH", "T", "Title", "Body", "{}");
        when(notificationRepository.findById(n.getId())).thenReturn(Optional.of(n));
        assertThat(service.markRead(owner, n.getId())).isTrue();
    }

    @Test
    void markReadForMissingNotificationReturnsFalse() {
        UUID id = UUID.randomUUID();
        when(notificationRepository.findById(id)).thenReturn(Optional.empty());
        assertThat(service.markRead(UUID.randomUUID(), id)).isFalse();
    }
}
