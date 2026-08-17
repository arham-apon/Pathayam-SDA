package com.pathayam.notification.web;

import com.pathayam.notification.amqp.RabbitConfig;
import com.pathayam.notification.amqp.RabbitContainerConfig;
import com.pathayam.notification.security.CurrentUser;
import com.pathayam.notification.security.SecurityConfig;
import com.pathayam.notification.service.NotificationQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.amqp.RabbitAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = NotificationController.class,
        excludeAutoConfiguration = RabbitAutoConfiguration.class,
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                classes = {RabbitConfig.class, RabbitContainerConfig.class, SecurityConfig.class}))
@AutoConfigureMockMvc(addFilters = false)
class NotificationControllerTest {

    @Autowired
    MockMvc mockMvc;

    @MockBean
    NotificationQueryService queryService;
    @MockBean
    CurrentUser currentUser;

    @Test
    void negativePageReturns400() throws Exception {
        when(queryService.list(any(UUID.class), anyInt(), anyInt(), anyBoolean()))
                .thenReturn(new PageImpl<>(List.of()));
        mockMvc.perform(get("/notifications").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    void unreadCountReturnsCount() throws Exception {
        when(currentUser.id()).thenReturn(UUID.randomUUID());
        when(queryService.unreadCount(any(UUID.class))).thenReturn(3L);
        mockMvc.perform(get("/notifications/unread-count"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3));
    }

    @Test
    void markReadForAnotherUsersNotificationReturns404() throws Exception {
        when(currentUser.id()).thenReturn(UUID.randomUUID());
        when(queryService.markRead(any(UUID.class), any(UUID.class))).thenReturn(false);
        mockMvc.perform(post("/notifications/{id}/read", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound());
    }

    @Test
    void markReadForOwnedNotificationReturns204() throws Exception {
        when(currentUser.id()).thenReturn(UUID.randomUUID());
        when(queryService.markRead(any(UUID.class), any(UUID.class))).thenReturn(true);
        mockMvc.perform(post("/notifications/{id}/read", UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isNoContent());
    }

    @Test
    void adminListForNonAdminReturns403() throws Exception {
        when(currentUser.id()).thenReturn(UUID.randomUUID());
        when(currentUser.hasRole("ADMIN")).thenReturn(false);
        mockMvc.perform(get("/notifications/user/{userId}", UUID.randomUUID()))
                .andExpect(status().isForbidden());
    }
}
