package com.pathayam.rider.messaging.consumer;

import com.pathayam.rider.config.AmqpConfig;
import com.pathayam.rider.messaging.EventParser;
import com.pathayam.rider.messaging.payload.TripStatusChangedPayload;
import com.pathayam.rider.service.RiderEventConsumerService;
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
    private final RiderEventConsumerService consumerService;

    public TripStatusChangedConsumer(EventParser eventParser, RiderEventConsumerService consumerService) {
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
