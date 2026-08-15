package com.pathayam.driver.messaging.consumer;

import com.pathayam.driver.config.AmqpConfig;
import com.pathayam.driver.messaging.EventParser;
import com.pathayam.driver.messaging.payload.TripStatusChangedPayload;
import com.pathayam.driver.service.DriverEventConsumerService;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class TripStatusChangedConsumer {

    private static final Logger log = LoggerFactory.getLogger(TripStatusChangedConsumer.class);

    private final EventParser eventParser;
    private final DriverEventConsumerService consumerService;

    public TripStatusChangedConsumer(EventParser eventParser, DriverEventConsumerService consumerService) {
        this.eventParser = eventParser;
        this.consumerService = consumerService;
    }

    @RabbitListener(queues = AmqpConfig.Q_TRIP_STATUS_CHANGED,
            containerFactory = "pathayamRabbitListenerContainerFactory")
    public void onMessage(Message message, Channel channel, @Header(AmqpHeaders.DELIVERY_TAG) long tag)
            throws IOException {
        EventParser.ParsedEvent<TripStatusChangedPayload> event = eventParser.parse(message.getBody(),
                TripStatusChangedPayload.class);
        try {
            consumerService.applyTripStatusChanged(event.eventId(), event.payload());
        } catch (DataIntegrityViolationException duplicate) {
            log.debug("Duplicate trip.status.changed eventId={} ignored", event.eventId());
        }
        channel.basicAck(tag, false);
    }
}
