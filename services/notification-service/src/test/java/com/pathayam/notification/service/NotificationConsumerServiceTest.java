package com.pathayam.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pathayam.notification.domain.Notification;
import com.pathayam.notification.domain.NotificationLog;
import com.pathayam.notification.domain.ProcessedEvent;
import com.pathayam.notification.events.EventEnvelope;
import com.pathayam.notification.repository.NotificationLogRepository;
import com.pathayam.notification.repository.NotificationRepository;
import com.pathayam.notification.repository.ProcessedEventRepository;
import com.pathayam.notification.template.NotificationTemplateService;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.dao.DataIntegrityViolationException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationConsumerServiceTest {

    @Mock
    ProcessedEventRepository processedEventRepository;
    @Mock
    NotificationRepository notificationRepository;
    @Mock
    NotificationLogRepository notificationLogRepository;
    @Mock
    RabbitTemplate rabbitTemplate;
    @Mock
    Channel channel;

    private ObjectMapper objectMapper;
    private NotificationEventProcessor processor;
    private NotificationConsumerService consumer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        NotificationTemplateService templateService = new NotificationTemplateService(objectMapper);
        processor = new NotificationEventProcessor(templateService, processedEventRepository,
                notificationRepository, notificationLogRepository);
        consumer = new NotificationConsumerService(objectMapper, processor, rabbitTemplate);
    }

    private EventEnvelope rideMatchedEnvelope() {
        ObjectNode p = objectMapper.createObjectNode();
        p.put("rideRequestId", UUID.randomUUID().toString());
        p.put("riderId", UUID.randomUUID().toString());
        p.put("driverId", UUID.randomUUID().toString());
        p.put("tripId", UUID.randomUUID().toString());
        p.put("vehicleType", "CAR");
        p.put("matchedAt", Instant.now().toString());
        p.put("pickupLatitude", 23.78);
        p.put("pickupLongitude", 90.41);
        p.put("dropoffLatitude", 23.75);
        p.put("dropoffLongitude", 90.39);
        p.put("estimatedDistanceKm", 6.482);
        p.put("estimatedFare", "222.60");
        return new EventEnvelope(UUID.randomUUID(), "ride.matched", Instant.now(), 1,
                UUID.randomUUID(), p);
    }

    private Message messageWithBody(byte[] body, String routingKey) {
        Message message = MessageBuilder.withBody(body)
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding("UTF-8")
                .build();
        message.getMessageProperties().setReceivedRoutingKey(routingKey);
        return message;
    }

    @Test
    void duplicateEventIsANoOp() {
        EventEnvelope e = rideMatchedEnvelope();
        when(processedEventRepository.existsById(e.eventId())).thenReturn(true);
        processor.process(e);
        verify(notificationRepository, never()).save(any(Notification.class));
        verify(processedEventRepository, never()).save(any(ProcessedEvent.class));
    }

    @Test
    void rideMatchedCreatesTwoNotificationRows() {
        EventEnvelope e = rideMatchedEnvelope();
        processor.process(e);
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(4)).save(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(Notification::getTitle)
                .containsExactlyInAnyOrder("Driver on the way", "Driver on the way",
                        "New trip assigned", "New trip assigned");
    }

    @Test
    void deliveryFailureMarksFailedAndDoesNotThrow() {
        EventEnvelope e = rideMatchedEnvelope();
        doThrow(new RuntimeException("SMTP down")).when(notificationLogRepository).save(any(NotificationLog.class));
        processor.process(e);
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(4)).save(captor.capture());
        assertThat(captor.getAllValues()).anyMatch(n -> "FAILED".equals(n.getStatus()));
    }

    @Test
    void unknownEventTypeAckedNoRows() {
        EventEnvelope e = new EventEnvelope(UUID.randomUUID(), "unknown.type", Instant.now(), 1,
                UUID.randomUUID(), objectMapper.createObjectNode());
        processor.process(e);
        verify(notificationRepository, never()).save(any(Notification.class));
    }

    @Test
    void malformedJsonRoutedToDlqAndAcked() throws Exception {
        byte[] body = "this is not json {".getBytes(StandardCharsets.UTF_8);
        Message message = messageWithBody(body, "pathayam.ride.matched");
        consumer.onEvent(message, channel);

        verify(rabbitTemplate).send(eq("pathayam.events.dlx"), eq("pathayam.ride.matched"), any(Message.class));
        verify(channel).basicAck(message.getMessageProperties().getDeliveryTag(), false);
    }

    @Test
    void concurrentRedeliveryDataIntegrityViolationIsAckedAsDuplicate() throws Exception {
        EventEnvelope e = rideMatchedEnvelope();
        byte[] body = objectMapper.writeValueAsBytes(e);
        Message message = messageWithBody(body, "pathayam.ride.matched");

        when(processedEventRepository.existsById(e.eventId())).thenReturn(false);
        doThrow(new DataIntegrityViolationException("duplicate key")).when(processedEventRepository).save(any());

        consumer.onEvent(message, channel);

        verify(channel).basicAck(message.getMessageProperties().getDeliveryTag(), false);
        verify(rabbitTemplate, never()).send(eq("pathayam.events.dlx"), eq("pathayam.ride.matched"), any(Message.class));
    }

    @Test
    void validEventProcessedAndAcked() throws Exception {
        EventEnvelope e = rideMatchedEnvelope();
        byte[] body = objectMapper.writeValueAsBytes(e);
        Message message = messageWithBody(body, "pathayam.ride.matched");

        consumer.onEvent(message, channel);

        verify(channel).basicAck(message.getMessageProperties().getDeliveryTag(), false);
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository, times(4)).save(captor.capture());
    }
}
